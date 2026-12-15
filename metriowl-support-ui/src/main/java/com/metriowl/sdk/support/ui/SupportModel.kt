package com.metriowl.sdk.support.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metriowl.sdk.MetriOwl
import com.metriowl.sdk.support.ConversationCategory
import com.metriowl.sdk.support.PendingMessage
import com.metriowl.sdk.support.StateRefreshReason
import com.metriowl.sdk.support.SupportCenter
import com.metriowl.sdk.support.SupportState
import com.metriowl.sdk.support.SupportUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** A report that the triggers (shake, screenshot, crash) prepared: the compose screen opens with it. */
class PreparedReport(
    val category: ConversationCategory,
    val screenshot: ByteArray? = null,
    val sessionId: String? = null,
    val message: String = ""
)

/** What the SDK screens show. One shared instance keeps the Compose state up to date from [SupportCenter]. */
object SupportModel {
    var state: SupportState? by mutableStateOf(null)
        private set
    var pending: List<PendingMessage> by mutableStateOf(emptyList())
        private set

    /** Counts up whenever a conversation changed on the server or in the queue; screens reload when it changes. */
    var revision: Int by mutableIntStateOf(0)
        private set

    /** Whether the chat window of the messenger is open. */
    var isChatOpen: Boolean by mutableStateOf(false)

    /** Whether the app switched shake-to-report on in its [MessengerOptions]. */
    internal var shakeConfigured: Boolean by mutableStateOf(false)

    /** Whether a shake can lead to the report offer at all (the user's own choice comes on top). */
    internal val offersShake: Boolean get() = shakeConfigured && state?.settings?.shakeEnabled != false

    /** A conversation to open (tap on a notification or on the bubble). */
    var requestedConversationId: String? by mutableStateOf(null)

    /** A report to start (screenshot or crash); the compose screen picks it up once. */
    var preparedReport: PreparedReport? by mutableStateOf(null)

    val unread: Int get() = state?.unread ?: 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var started = false

    /** Starts listening to the support client. Safe to call more than once; does nothing before `MetriOwl.instance.initialize`. */
    fun start() {
        if (started || !MetriOwl.instance.isConfigured) return
        started = true
        val center = SupportCenter.shared
        center.start()
        state = center.currentState
        pending = center.pendingMessages()
        // The flow also emits null when the user deletes their support data.
        scope.launch { center.stateFlow.collect { state = it } }
        scope.launch {
            center.updates.collect { update ->
                when (update) {
                    is SupportUpdate.State -> Unit // stateFlow is the single source of truth
                    SupportUpdate.Outbox -> { pending = center.pendingMessages(); revision++ }
                    is SupportUpdate.ConversationChanged -> revision++
                }
            }
        }
    }

    suspend fun refresh(reason: StateRefreshReason = StateRefreshReason.Manual) {
        if (!MetriOwl.instance.isConfigured) return
        runCatching { SupportCenter.shared.refreshState(reason) }
    }

    fun openChat(conversationId: String? = null) {
        requestedConversationId = conversationId
        isChatOpen = true
    }

    fun closeChat() {
        isChatOpen = false
        scope.launch { refresh(StateRefreshReason.Manual) }
    }
}
