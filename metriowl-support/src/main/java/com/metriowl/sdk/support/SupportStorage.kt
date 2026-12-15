package com.metriowl.sdk.support

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A request that waits for the network (new conversation, message, announcement receipt). */
internal data class OutboxItem(
    val id: String,
    /** Created once when the item is queued and kept for every retry, so the server never stores a message twice. */
    val idempotencyKey: String,
    val kind: Kind,
    val conversationId: String? = null,
    val category: String? = null,
    val subject: String? = null,
    val body: String = "",
    val diagnosticsConsent: Boolean = false,
    val sessionId: String? = null,
    val appVersion: String? = null,
    val appStateJson: String? = null,
    /** File names inside the outbox directory, with their content types. */
    val imageFiles: List<QueuedImage> = emptyList(),
    val announcementId: String? = null,
    val receiptKind: String? = null,
    val createdAtMillis: Long,
    val attempts: Int = 0,
    val nextAttemptAtMillis: Long? = null,
    /** A server deadline, unlike the local backoff, also applies after reconnecting. */
    val retryNotBeforeMillis: Long? = null,
    /** A permanent failure (4xx): never retried. */
    val failureDetail: String? = null
) {
    enum class Kind(val wire: String) {
        CreateConversation("createConversation"), SendMessage("sendMessage"), Receipt("receipt");

        companion object {
            fun of(wire: String): Kind? = entries.firstOrNull { it.wire == wire }
        }
    }

    data class QueuedImage(val file: String, val contentType: String)

    val isFailed: Boolean get() = failureDetail != null

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("idempotency_key", idempotencyKey).put("kind", kind.wire)
        .putOpt("conversation_id", conversationId).putOpt("category", category).putOpt("subject", subject)
        .put("body", body).put("diagnostics_consent", diagnosticsConsent)
        .putOpt("session_id", sessionId).putOpt("app_version", appVersion).putOpt("app_state", appStateJson)
        .put("images", JSONArray().also { array -> imageFiles.forEach { array.put(JSONObject().put("file", it.file).put("content_type", it.contentType)) } })
        .putOpt("announcement_id", announcementId).putOpt("receipt_kind", receiptKind)
        .put("created_at", createdAtMillis).put("attempts", attempts)
        .putOpt("next_attempt_at", nextAttemptAtMillis).putOpt("retry_not_before", retryNotBeforeMillis)
        .putOpt("failure_detail", failureDetail)

    companion object {
        fun fromJson(json: JSONObject): OutboxItem? {
            val kind = Kind.of(json.optString("kind")) ?: return null
            fun str(key: String): String? = if (json.isNull(key)) null else json.optString(key)
            val images = json.optJSONArray("images")
            return OutboxItem(
                id = str("id") ?: return null,
                idempotencyKey = str("idempotency_key") ?: return null,
                kind = kind,
                conversationId = str("conversation_id"), category = str("category"), subject = str("subject"),
                body = json.optString("body", ""), diagnosticsConsent = json.optBoolean("diagnostics_consent"),
                sessionId = str("session_id"), appVersion = str("app_version"), appStateJson = str("app_state"),
                imageFiles = images?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { QueuedImage(it.optString("file"), it.optString("content_type")) } } } ?: emptyList(),
                announcementId = str("announcement_id"), receiptKind = str("receipt_kind"),
                createdAtMillis = json.optLong("created_at"), attempts = json.optInt("attempts"),
                nextAttemptAtMillis = if (json.isNull("next_attempt_at")) null else json.optLong("next_attempt_at"),
                retryNotBeforeMillis = if (json.isNull("retry_not_before")) null else json.optLong("retry_not_before"),
                failureDetail = str("failure_detail")
            )
        }
    }
}

internal data class PendingPush(
    val provider: String,
    val token: String,
    val announcements: Boolean?,
    val synced: Boolean
) {
    fun toJson(): JSONObject = JSONObject().put("provider", provider).put("token", token).putOpt("announcements", announcements).put("synced", synced)

    companion object {
        fun fromJson(json: JSONObject) = PendingPush(
            provider = json.optString("provider", "fcm"), token = json.optString("token"),
            announcements = if (json.isNull("announcements")) null else json.optBoolean("announcements"), synced = json.optBoolean("synced")
        )
    }
}

/** Everything the SDK remembers between runs. One JSON file, written atomically, in the folder Android does not back up. */
internal class SupportPersistence(
    var etag: String? = null,
    /** The last answer of `GET /state`, as received. */
    var stateJson: String? = null,
    var outbox: MutableList<OutboxItem> = ArrayList(),
    /** Announcements the user has seen. Kept locally so that they do not return after a failed receipt. */
    var shownAnnouncements: MutableList<String> = ArrayList(),
    var push: PendingPush? = null
) {
    val state: SupportState?
        get() = stateJson?.let { json -> try { SupportJson.state(JSONObject(json)) } catch (_: Exception) { null } }

    fun toJson(): String = JSONObject()
        .putOpt("etag", etag).putOpt("state", stateJson)
        .put("outbox", JSONArray().also { array -> outbox.forEach { array.put(it.toJson()) } })
        .put("shown_announcements", JSONArray(shownAnnouncements))
        .putOpt("push", push?.toJson())
        .toString()

    companion object {
        fun fromJson(text: String): SupportPersistence {
            val json = JSONObject(text)
            val outbox = json.optJSONArray("outbox")
            val shown = json.optJSONArray("shown_announcements")
            return SupportPersistence(
                etag = if (json.isNull("etag")) null else json.optString("etag"),
                stateJson = if (json.isNull("state")) null else json.optString("state"),
                outbox = outbox?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(OutboxItem::fromJson) }.toMutableList() } ?: ArrayList(),
                shownAnnouncements = shown?.let { a -> (0 until a.length()).map { a.getString(it) }.toMutableList() } ?: ArrayList(),
                push = json.optJSONObject("push")?.let(PendingPush::fromJson)
            )
        }
    }
}

/** Reads and writes [SupportPersistence] and the queued picture files. */
internal class SupportStorage(val directory: File) {
    private val file = File(directory, "support.json")
    private val outboxDirectory = File(directory, "outbox")
    private val lock = Any()

    init {
        outboxDirectory.mkdirs()
    }

    fun load(): SupportPersistence = synchronized(lock) {
        try {
            if (file.exists()) SupportPersistence.fromJson(file.readText()) else SupportPersistence()
        } catch (_: Exception) {
            SupportPersistence()
        }
    }

    fun save(value: SupportPersistence) {
        synchronized(lock) {
            try {
                directory.mkdirs()
                val temporary = File(directory, "support.json.tmp")
                temporary.writeText(value.toJson())
                if (!temporary.renameTo(file)) {
                    file.writeText(value.toJson())
                    temporary.delete()
                }
            } catch (_: Exception) {
                // The queue then lives in memory for this run.
            }
        }
    }

    fun writeImage(data: ByteArray, name: String) {
        try {
            outboxDirectory.mkdirs()
            File(outboxDirectory, name).writeBytes(data)
        } catch (error: Exception) {
            throw SupportError.Storage("The picture could not be stored.", error)
        }
    }

    fun readImage(name: String): ByteArray? = try {
        File(outboxDirectory, name).readBytes()
    } catch (_: Exception) {
        null
    }

    fun removeImage(name: String) {
        File(outboxDirectory, name).delete()
    }

    fun wipe() {
        synchronized(lock) {
            directory.deleteRecursively()
            outboxDirectory.mkdirs()
        }
    }

    companion object {
        /** In `noBackupFilesDir`: neither Auto Backup nor a device transfer takes it along. */
        fun defaultDirectory(context: Context): File = File(File(context.noBackupFilesDir, "MetriOwl"), "Support")
    }
}
