package com.metriowl.sdk.support

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.metriowl.sdk.MetriOwl
import com.metriowl.sdk.MetriOwlConfiguration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/** A message the user wrote that has not reached the server yet. */
data class PendingMessage(
    val id: String,
    /** Null for a new conversation. */
    val conversationId: String?,
    val category: ConversationCategory?,
    val subject: String?,
    val body: String,
    val imageCount: Int,
    val createdAtMillis: Long,
    /** Set when the server refused the message for good (for example a limit). */
    val failureDetail: String?
)

/** A picture the user picked: the original bytes and the rectangles covered in black. */
class DraftImage(val data: ByteArray, val redactions: List<NormalizedRect> = emptyList())

/** What a draft of a new conversation contains. */
class NewConversationDraft(
    val category: ConversationCategory,
    val body: String,
    val subject: String = "",
    val images: List<DraftImage> = emptyList(),
    val diagnosticsConsent: Boolean = true,
    /** Overrides the analytics session (for example the session of the run that crashed). */
    val sessionId: String? = null
)

/** What a draft of a message contains. */
class MessageDraft(
    val body: String,
    val images: List<DraftImage> = emptyList(),
    val diagnosticsConsent: Boolean = false
)

sealed interface ConversationSubmission {
    class Sent(val conversation: Conversation) : ConversationSubmission

    /** No connection or the server is busy: the message waits in the queue and is sent later with the same Idempotency-Key. */
    class Queued(val pending: PendingMessage) : ConversationSubmission
}

sealed interface MessageSubmission {
    class Sent(val message: SentMessage) : MessageSubmission
    class Queued(val pending: PendingMessage) : MessageSubmission
}

/** Why the SDK reads the state. */
enum class StateRefreshReason { Launch, Foreground, ChatOpen, Poll, Manual }

/** Changes the UI reacts to. */
sealed interface SupportUpdate {
    class State(val state: SupportState) : SupportUpdate
    data object Outbox : SupportUpdate
    class ConversationChanged(val id: String) : SupportUpdate
}

/** What is attached to a report when the user agreed to send diagnostics. */
data class DiagnosticsSnapshot(val sessionId: String?, val appVersion: String?, val appState: JSONObject?)

/**
 * The protocol client: registration, state polling with ETag, conversations, offline queue, announcements and push token.
 *
 * Use [shared] (or `MetriOwl.instance.support`) in an app. It needs `MetriOwl.instance.initialize(...)` first.
 * Shadow-banned installations get the same answers as everybody else (see the protocol), so nothing here branches on that.
 */
class SupportCenter internal constructor(
    private val transport: HttpTransport,
    secretsProvider: () -> SecretStore,
    storageProvider: () -> SupportStorage,
    private val configurationProvider: () -> MetriOwlConfiguration?,
    private val sessionProvider: () -> String? = { null },
    private val languageProvider: () -> String = { "en" },
    private val clock: () -> Instant = { Instant.now() },
    private val platform: String = "android",
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val random: () -> Double = { Random.nextDouble() },
    private val contextProvider: () -> Context? = { null }
) {
    private val secrets: SecretStore by lazy(secretsProvider)
    private val storage: SupportStorage by lazy(storageProvider)
    private val persistence: SupportPersistence by lazy { storage.load().also { _state.value = it.state } }

    private val _state = MutableStateFlow<SupportState?>(null)
    private val _updates = MutableSharedFlow<SupportUpdate>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val registrationMutex = Mutex()
    private val outboxMutex = Mutex()
    private val pushMutex = Mutex()
    // Only keep outcomes for active callers. A later retry has no caller to collect its result.
    private val results = ConcurrentHashMap<String, ItemOutcome>()

    @Volatile private var lastStateRefresh: Instant? = null
    @Volatile private var stateFailures = 0
    @Volatile private var foreground = true
    @Volatile private var chatOpen = false
    @Volatile private var offline = false
    @Volatile private var nextPollFloor: Instant? = null
    @Volatile private var appStateProvider: (() -> JSONObject?)? = null
    private var pollJob: Job? = null
    private var started = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** The last known state (from this run or the previous one); null before the first answer. */
    val stateFlow: StateFlow<SupportState?> get() { persistence; return _state }

    /** Changes of the state, the queue and conversations. */
    val updates: SharedFlow<SupportUpdate> get() = _updates

    /** The last known state. */
    val currentState: SupportState? get() = synchronized(this) { persistence.state }

    /** Whether the SDK is initialized and can talk to the server. */
    val isConfigured: Boolean get() = configurationProvider() != null

    // MARK: Configuration

    /**
     * Gives the SDK the app's own state to attach to a report. Called only when the user agreed to send diagnostics.
     * Keep it small and free of personal data (at most 16 KB; the server masks e-mail addresses and tokens).
     */
    fun setAppStateProvider(provider: (() -> JSONObject?)?) {
        appStateProvider = provider
    }

    /**
     * Starts what runs in the background: reading the state at launch, in the foreground and while a chat is open, and
     * sending queued messages when the network is back. Safe to call more than once.
     */
    fun start() {
        synchronized(this) {
            if (started) return
            started = true
        }
        persistence
        foreground = MetriOwl.instance.isInForeground || foreground
        MetriOwl.instance.addForegroundListener { active -> scope.launch { setForeground(active) } }
        startMonitoringNetwork()
        scope.launch { refreshState(StateRefreshReason.Launch) }
    }

    private fun api(): Pair<SupportApi, MetriOwlConfiguration> {
        val configuration = configurationProvider() ?: throw SupportError.NotConfigured()
        return SupportApi(configuration.baseUrl, configuration.appKey, configuration.installationId, languageProvider()) to configuration
    }

    private fun account(configuration: MetriOwlConfiguration): String = "${configuration.appKey}|${configuration.installationId}"

    private fun save() = storage.save(persistence)

    private fun publish(update: SupportUpdate) {
        _updates.tryEmit(update)
    }

    // MARK: Registration and authenticated requests

    private suspend fun ensureSecret(): String {
        val (api, configuration) = api()
        val account = account(configuration)
        secrets.secret(account)?.let { return it }
        return registrationMutex.withLock {
            secrets.secret(account)?.let { return@withLock it }
            val response = transport.send(api.register(platform))
            val registration = api.decode(response, SupportJson::registration)
            secrets.store(registration.secret, account)
            registration.secret
        }
    }

    /** Sends an authenticated request. A 401 `invalid_installation` (secret lost or replaced) registers again and repeats once. */
    private suspend fun authenticated(build: (SupportApi, String) -> HttpRequest?): Pair<HttpResponse, SupportApi> {
        var attempt = 0
        while (true) {
            val secret = ensureSecret()
            val (api, configuration) = api()
            val request = build(api, secret) ?: throw SupportError.InvalidResponse("Invalid path")
            val response = transport.send(request)
            if (response.status == 401 && attempt == 0 && SupportApi.error(response).isInvalidInstallation) {
                secrets.removeSecret(account(configuration))
                attempt++
                continue
            }
            return response to api
        }
    }

    // MARK: State

    /**
     * Reads the state (bubble, expected response time, announcements) with `If-None-Match`. Does nothing in the background
     * and never more often than every few seconds unless forced.
     */
    suspend fun refreshState(reason: StateRefreshReason = StateRefreshReason.Manual): SupportState? {
        if (!foreground && reason == StateRefreshReason.Poll) return currentState
        val now = clock()
        val last = lastStateRefresh
        if (reason != StateRefreshReason.Manual && reason != StateRefreshReason.ChatOpen && last != null &&
            now.toEpochMilli() - last.toEpochMilli() < MINIMUM_STATE_INTERVAL_SECONDS * 1000
        ) {
            if (foreground && reason == StateRefreshReason.Foreground) syncPushTokenIfNeeded()
            return currentState
        }
        lastStateRefresh = now
        return try {
            val etag = synchronized(this) { persistence.etag }
            val (response, api) = authenticated { api, secret -> api.state(secret, etag) }
            val state = if (response.status == 304) {
                currentState
            } else {
                val updated = api.decode(response, SupportJson::state)
                synchronized(this) {
                    persistence.stateJson = String(response.body, Charsets.UTF_8)
                    persistence.etag = response.header("ETag")
                    save()
                }
                _state.value = updated
                publish(SupportUpdate.State(updated))
                updated
            }
            stateFailures = 0
            // A 304 validates the cached state; it says nothing about locally queued work.
            if (foreground) {
                syncPushTokenIfNeeded()
                flushOutbox()
            }
            state
        } catch (error: CancellationException) {
            throw error
        } catch (error: SupportError) {
            stateFailures++
            error.retryAfter?.let { nextPollFloor = clock().plusMillis((it * 1000).toLong()) }
            currentState
        } catch (_: Exception) {
            stateFailures++
            currentState
        }
    }

    /** Tells the SDK whether the app is in the foreground. In the background nothing is polled. */
    suspend fun setForeground(active: Boolean) {
        foreground = active
        if (active) {
            refreshState(StateRefreshReason.Foreground)
            flushOutbox()
            restartPolling()
        } else {
            pollJob?.cancel()
            pollJob = null
        }
    }

    /** While a chat is open the SDK polls every 45 seconds (longer after failures). */
    suspend fun setChatOpen(open: Boolean) {
        chatOpen = open
        if (open) refreshState(StateRefreshReason.ChatOpen)
        restartPolling()
    }

    @Synchronized
    private fun restartPolling() {
        pollJob?.cancel()
        pollJob = null
        if (!chatOpen || !foreground) return
        pollJob = scope.launch {
            while (isActive) {
                delay((nextPollDelaySeconds() * 1000).toLong())
                refreshState(StateRefreshReason.Poll)
            }
        }
    }

    /** The waiting time before the next poll, in seconds. */
    internal fun nextPollDelaySeconds(): Double {
        val delay = Backoff.chat.delay(stateFailures, jitter = random())
        val floor = nextPollFloor ?: return delay
        return maxOf(delay, (floor.toEpochMilli() - clock().toEpochMilli()) / 1000.0)
    }

    private fun startMonitoringNetwork() {
        val context = contextProvider() ?: return
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { networkChanged(satisfied = true) }
            }

            override fun onLost(network: Network) {
                offline = true
            }
        }
        try {
            manager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (_: SecurityException) {
            // Without the network state permission the queue is still retried with the state polls.
        }
    }

    internal suspend fun networkChanged(satisfied: Boolean) {
        val wasOffline = offline
        offline = !satisfied
        if (foreground && satisfied && (wasOffline || hasPending)) flushOutbox(ignoreSchedule = true)
    }

    // MARK: Conversations

    suspend fun conversations(): List<Conversation> {
        val (response, api) = authenticated { api, secret -> api.conversations(secret) }
        return api.decode(response, SupportJson::conversationList)
    }

    suspend fun conversation(id: String): Conversation {
        val (response, api) = authenticated { api, secret -> api.conversation(id, secret) }
        return api.decode(response, SupportJson::conversation)
    }

    /** Marks the team's replies as read. */
    suspend fun markRead(conversationId: String) {
        try {
            val (response, api) = authenticated { api, secret -> api.markRead(conversationId, secret) }
            api.check(response)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // A failed receipt did not change the conversation. Do not trigger another reload.
            return
        }
        synchronized(this) {
            persistence.etag = null
            save()
        }
        publish(SupportUpdate.ConversationChanged(conversationId))
    }

    suspend fun rate(conversationId: String, rating: ConversationRating) {
        val (response, api) = authenticated { api, secret -> api.rate(conversationId, rating, secret) }
        api.check(response)
        publish(SupportUpdate.ConversationChanged(conversationId))
    }

    /** Downloads a picture of a conversation or an announcement ([Attachment.url] or [Announcement.imagePath]). */
    suspend fun data(path: String): ByteArray {
        val (response, api) = authenticated { api, secret -> api.resource(path, secret) }
        api.check(response)
        return response.body
    }

    suspend fun attachmentData(attachment: Attachment): ByteArray = data(attachment.url)

    // MARK: Sending (queue)

    /**
     * Writes a new conversation. The message is stored first and sent right away; when that does not work (offline, busy
     * server), it stays queued and goes out later with the same Idempotency-Key.
     */
    suspend fun createConversation(draft: NewConversationDraft): ConversationSubmission {
        validate(draft.body, draft.subject, draft.images.isNotEmpty())
        val item = makeItem(
            OutboxItem.Kind.CreateConversation, null, draft.body, draft.images, draft.diagnosticsConsent, draft.sessionId
        ).copy(category = draft.category.rawValue, subject = draft.subject.trim())
        return when (val outcome = enqueueAndSend(item)) {
            is ItemOutcome.Sent -> ConversationSubmission.Sent(outcome.conversation ?: throw SupportError.InvalidResponse("No conversation"))
            ItemOutcome.Queued -> ConversationSubmission.Queued(pendingMessage(item.id) ?: pending(item))
            is ItemOutcome.Failed -> throw outcome.error
        }
    }

    /** Sends a message into a conversation; same queueing as [createConversation]. */
    suspend fun send(draft: MessageDraft, conversationId: String): MessageSubmission {
        validate(draft.body, "", draft.images.isNotEmpty())
        val item = makeItem(OutboxItem.Kind.SendMessage, conversationId, draft.body, draft.images, draft.diagnosticsConsent, null)
        return when (val outcome = enqueueAndSend(item)) {
            is ItemOutcome.Sent -> MessageSubmission.Sent(outcome.message ?: throw SupportError.InvalidResponse("No message"))
            ItemOutcome.Queued -> MessageSubmission.Queued(pendingMessage(item.id) ?: pending(item))
            is ItemOutcome.Failed -> throw outcome.error
        }
    }

    /** Messages that wait for the network or failed for good, oldest first. */
    fun pendingMessages(): List<PendingMessage> = synchronized(this) {
        persistence.outbox.filter { it.kind != OutboxItem.Kind.Receipt }.map(::pending)
    }

    /** Whether anything waits to be sent. */
    val hasPending: Boolean get() = synchronized(this) { persistence.outbox.any { !it.isFailed } }

    /** Deletes a queued message (also a failed one). */
    fun discardPending(id: String) {
        synchronized(this) {
            val index = persistence.outbox.indexOfFirst { it.id == id }
            if (index < 0) return
            val item = persistence.outbox.removeAt(index)
            item.imageFiles.forEach { storage.removeImage(it.file) }
            save()
        }
        publish(SupportUpdate.Outbox)
    }

    private fun validate(body: String, subject: String, hasImages: Boolean) {
        if (body.isBlank() && !hasImages) throw SupportError.Api(422, "message_required", "Write a message or add a picture.")
        if (body.codePointCount(0, body.length) > MAX_BODY) throw SupportError.Api(422, "message_too_long", "The message is too long.")
        if (subject.codePointCount(0, subject.length) > MAX_SUBJECT) throw SupportError.Api(422, "subject_too_long", "The subject is too long.")
    }

    /** What would be attached to a report with diagnostics: the analytics session, the app version and the app state. */
    fun captureDiagnostics(sessionOverride: String? = null): DiagnosticsSnapshot {
        val appState = try {
            appStateProvider?.invoke()?.takeIf { it.toString().toByteArray(Charsets.UTF_8).size <= MAX_APP_STATE_BYTES }
        } catch (_: Exception) {
            null
        }
        return DiagnosticsSnapshot(sessionOverride ?: sessionProvider(), configurationProvider()?.appVersion, appState)
    }

    private suspend fun makeItem(
        kind: OutboxItem.Kind, conversationId: String?, body: String, images: List<DraftImage>,
        diagnostics: Boolean, sessionOverride: String?
    ): OutboxItem {
        if (images.size > MAX_IMAGES) throw SupportError.Api(413, "too_many_attachments", "At most 5 pictures per message.")
        val id = UUID.randomUUID().toString()
        var item = OutboxItem(
            id = id, idempotencyKey = UUID.randomUUID().toString(), kind = kind, conversationId = conversationId,
            body = body.trim(), diagnosticsConsent = diagnostics, createdAtMillis = clock().toEpochMilli(),
            appVersion = configurationProvider()?.appVersion
        )
        if (diagnostics) {
            val snapshot = captureDiagnostics(sessionOverride)
            item = item.copy(sessionId = snapshot.sessionId, appStateJson = snapshot.appState?.toString())
        }
        // Every picture is re-encoded here, before it is written to disk: no metadata, covered areas really black.
        val queued = ArrayList<OutboxItem.QueuedImage>()
        try {
            images.forEachIndexed { index, image ->
                val clean = withContext(Dispatchers.Default) { ImageSanitizer.sanitize(image.data, image.redactions) }
                val name = "$id-$index.${clean.filenameExtension}"
                storage.writeImage(clean.data, name)
                queued.add(OutboxItem.QueuedImage(name, clean.contentType))
            }
        } catch (error: Exception) {
            queued.forEach { storage.removeImage(it.file) }
            throw error
        }
        return item.copy(imageFiles = queued)
    }

    private fun pending(item: OutboxItem) = PendingMessage(
        id = item.id, conversationId = item.conversationId, category = item.category?.let(ConversationCategory::of),
        subject = item.subject, body = item.body, imageCount = item.imageFiles.size, createdAtMillis = item.createdAtMillis,
        failureDetail = item.failureDetail
    )

    private fun pendingMessage(id: String): PendingMessage? = synchronized(this) { persistence.outbox.firstOrNull { it.id == id }?.let(::pending) }

    internal sealed interface ItemOutcome {
        class Sent(val conversation: Conversation? = null, val message: SentMessage? = null) : ItemOutcome
        data object Queued : ItemOutcome
        class Failed(val error: SupportError) : ItemOutcome
    }

    private suspend fun enqueueAndSend(item: OutboxItem): ItemOutcome {
        results[item.id] = ItemOutcome.Queued
        try {
            synchronized(this) {
                persistence.outbox.add(item)
                save()
            }
            publish(SupportUpdate.Outbox)
            flushOutbox()
            return results.getValue(item.id)
        } finally {
            results.remove(item.id)
        }
    }

    // MARK: Outbox

    /** Sends what waits in the queue, oldest first. Stops at the first item that must wait (no connection, 429, 5xx) to keep the order. */
    internal suspend fun flushOutbox(ignoreSchedule: Boolean = false) {
        if (configurationProvider() == null) return
        outboxMutex.withLock { processOutbox(ignoreSchedule) }
    }

    private suspend fun processOutbox(ignoreSchedule: Boolean) {
        while (true) {
            val item = synchronized(this) { persistence.outbox.firstOrNull { !it.isFailed } } ?: break
            val next = if (ignoreSchedule) item.retryNotBeforeMillis else item.nextAttemptAtMillis
            if (next != null && next > clock().toEpochMilli()) break
            try {
                val result = deliver(item)
                results.replace(item.id, result)
                discardPending(item.id)
                (result.conversation?.id ?: result.message?.conversationId)?.let { publish(SupportUpdate.ConversationChanged(it)) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: SupportError) {
                if (error.isRetryable) {
                    val attempts = item.attempts + 1
                    val wait = Backoff.outbox.delay(attempts - 1, error.retryAfter, random())
                    val now = clock().toEpochMilli()
                    updatePending(item.copy(
                        attempts = attempts, nextAttemptAtMillis = now + (wait * 1000).toLong(),
                        retryNotBeforeMillis = error.retryAfter?.let { now + (it * 1000).toLong() }
                    ))
                    break
                }
                if (item.kind == OutboxItem.Kind.Receipt || results.replace(item.id, ItemOutcome.Failed(error)) != null) {
                    // A withdrawn announcement needs no receipt. Immediate refusals go back to the editor.
                    discardPending(item.id)
                } else {
                    // A queued message has already left the editor. Keep the failed draft visible until discarded.
                    updatePending(item.copy(failureDetail = error.message.orEmpty()))
                }
            } catch (_: Exception) {
                break
            }
        }
    }

    private fun updatePending(item: OutboxItem) {
        synchronized(this) {
            // The user can discard a message while its request is in flight.
            val index = persistence.outbox.indexOfFirst { it.id == item.id }
            if (index < 0) return
            persistence.outbox[index] = item
            save()
        }
        publish(SupportUpdate.Outbox)
    }

    private suspend fun deliver(item: OutboxItem): ItemOutcome.Sent {
        when (item.kind) {
            OutboxItem.Kind.Receipt -> {
                val announcementId = item.announcementId
                val kind = AnnouncementReceiptKind.entries.firstOrNull { it.wire == item.receiptKind }
                if (announcementId == null || kind == null) return ItemOutcome.Sent()
                val (response, api) = authenticated { api, secret -> api.receipt(announcementId, kind, secret) }
                api.check(response)
                return ItemOutcome.Sent()
            }
            OutboxItem.Kind.CreateConversation, OutboxItem.Kind.SendMessage -> {
                val payload = makePayload(item)
                val (response, api) = authenticated { api, secret ->
                    if (item.kind == OutboxItem.Kind.CreateConversation) {
                        api.createConversation(payload, item.idempotencyKey, secret)
                    } else {
                        api.sendMessage(item.conversationId.orEmpty(), payload, item.idempotencyKey, secret)
                    }
                }
                return if (item.kind == OutboxItem.Kind.CreateConversation) {
                    ItemOutcome.Sent(conversation = api.decode(response, SupportJson::conversation))
                } else {
                    ItemOutcome.Sent(message = api.decode(response, SupportJson::sentMessage))
                }
            }
        }
    }

    private fun makePayload(item: OutboxItem): MessagePayload {
        val images = item.imageFiles.mapIndexedNotNull { index, queued ->
            storage.readImage(queued.file)?.let {
                PreparedImage(it, queued.contentType, "image-${index + 1}.${if (queued.contentType == "image/png") "png" else "jpg"}")
            }
        }
        val appState = item.appStateJson?.let { try { JSONObject(it) } catch (_: Exception) { null } }
        return MessagePayload(item.category, item.subject, item.body, item.diagnosticsConsent, item.sessionId, item.appVersion, appState, images)
    }

    // MARK: Announcements

    /** The announcement to show now: the one in the state that the user has not seen on this device. */
    fun announcementToPresent(): Announcement? = synchronized(this) {
        val seen = persistence.shownAnnouncements.toSet()
        persistence.state?.announcements?.firstOrNull { it.id !in seen }
    }

    /**
     * Remembers that the user saw an announcement (so that it never returns, even when the receipt fails) and reports it.
     * A receipt that cannot be sent waits in the queue.
     */
    suspend fun reportAnnouncement(id: String, kind: AnnouncementReceiptKind) {
        synchronized(this) {
            if (id !in persistence.shownAnnouncements) {
                persistence.shownAnnouncements.add(id)
                if (persistence.shownAnnouncements.size > 200) repeat(100) { persistence.shownAnnouncements.removeAt(0) }
            }
            val duplicate = persistence.outbox.any { it.kind == OutboxItem.Kind.Receipt && it.announcementId == id && it.receiptKind == kind.wire }
            if (!duplicate) {
                persistence.outbox.add(
                    OutboxItem(
                        id = UUID.randomUUID().toString(), idempotencyKey = UUID.randomUUID().toString(), kind = OutboxItem.Kind.Receipt,
                        announcementId = id, receiptKind = kind.wire, createdAtMillis = clock().toEpochMilli()
                    )
                )
            }
            save()
        }
        flushOutbox()
    }

    // MARK: Push token

    /**
     * Sends the FCM registration token. Call it from `FirebaseMessagingService.onNewToken` and after the user allowed
     * notifications (see `MetriOwlPush`).
     *
     * @param token The token Firebase delivered.
     * @param announcements True if the user wants announcements as push too; null keeps the earlier choice.
     */
    suspend fun registerPushToken(token: String, announcements: Boolean? = null) {
        if (token.isBlank()) return
        synchronized(this) {
            persistence.push = PendingPush("fcm", token, announcements ?: persistence.push?.announcements, synced = false)
            save()
        }
        syncPushTokenIfNeeded()
    }

    /** Sets the choice for announcement pushes and reports it with the next token call. */
    suspend fun setAnnouncementPush(enabled: Boolean) {
        synchronized(this) {
            val push = persistence.push ?: return
            persistence.push = push.copy(announcements = enabled, synced = false)
            save()
        }
        syncPushTokenIfNeeded()
    }

    // Keep requests in order even when the user changes consent while the token is being sent.
    private suspend fun syncPushTokenIfNeeded() = pushMutex.withLock {
        val snapshot = synchronized(this) { persistence.push }?.takeIf { !it.synced } ?: return@withLock
        try {
            val (response, api) = authenticated { api, secret ->
                api.putPushToken(snapshot.provider, snapshot.token, null, snapshot.announcements, secret)
            }
            api.check(response)
            synchronized(this) {
                if (persistence.push == snapshot) {
                    persistence.push = snapshot.copy(synced = true)
                    save()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Retried with the next state request.
        }
    }

    /** Removes the token and the announcement consent on the server (user turned push off or signed out). */
    suspend fun removePushToken() {
        synchronized(this) {
            persistence.push = null
            save()
        }
        pushMutex.withLock {
            val (response, api) = authenticated { api, secret -> api.deletePushToken(secret) }
            api.check(response)
        }
    }

    // MARK: Deletion

    /** Deletes everything the installation has in the support area, on the server and on this device. */
    suspend fun deleteEverything() {
        val (response, api) = authenticated { api, secret -> api.deleteInstallation(secret) }
        api.check(response)
        val (_, configuration) = api()
        secrets.removeSecret(account(configuration))
        synchronized(this) {
            storage.wipe()
            persistence.etag = null
            persistence.stateJson = null
            persistence.outbox = ArrayList()
            persistence.shownAnnouncements = ArrayList()
            persistence.push = null
        }
        _state.value = null
        publish(SupportUpdate.Outbox)
    }

    companion object {
        /** The minimum time between two state requests triggered by the app (foreground changes are cheap with ETag, but counted). */
        const val MINIMUM_STATE_INTERVAL_SECONDS = 5L
        const val MAX_BODY = 8000
        const val MAX_SUBJECT = 200
        const val MAX_IMAGES = 5
        const val MAX_APP_STATE_BYTES = 16_384

        /** The client of the app. */
        @JvmStatic
        val shared: SupportCenter by lazy {
            SupportCenter(
                transport = UrlConnectionTransport(),
                secretsProvider = { KeystoreSecretStore(requireContext()) },
                storageProvider = { SupportStorage(SupportStorage.defaultDirectory(requireContext())) },
                configurationProvider = { MetriOwl.instance.configuration },
                sessionProvider = { MetriOwl.instance.sessionId },
                languageProvider = { Locale.getDefault().language.ifEmpty { "en" } },
                contextProvider = { MetriOwl.instance.applicationContext }
            )
        }

        private fun requireContext(): Context = MetriOwl.instance.applicationContext ?: throw SupportError.NotConfigured()
    }
}

/** The support client (conversations, queue, announcements, push token). */
val MetriOwl.support: SupportCenter get() = SupportCenter.shared
