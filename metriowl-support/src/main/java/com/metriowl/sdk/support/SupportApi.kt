package com.metriowl.sdk.support

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID

/** A picture ready for upload (already re-encoded without metadata). */
internal class PreparedImage(val data: ByteArray, val contentType: String, val filename: String)

/** The fields of a conversation or a message. */
internal class MessagePayload(
    val category: String?,
    val subject: String?,
    val body: String,
    val diagnosticsConsent: Boolean,
    val sessionId: String? = null,
    val appVersion: String? = null,
    val appState: JSONObject? = null,
    val images: List<PreparedImage> = emptyList()
)

/** Builds the requests of the support protocol and reads the answers. Pure: no network, no state. */
internal class SupportApi(
    private val baseUrl: String,
    private val appKey: String,
    private val installationId: String,
    private val language: String = "en"
) {
    // MARK: Requests

    fun register(platform: String): HttpRequest = request(
        "POST", "/register", authed = null,
        json = JSONObject().put("installation_id", installationId).put("locale", language).put("platform", platform)
    )

    fun state(secret: String, etag: String?): HttpRequest = request("GET", "/state", secret, etag = etag)

    fun conversations(secret: String): HttpRequest = request("GET", "/conversations", secret)

    fun conversation(id: String, secret: String): HttpRequest = request("GET", "/conversations/$id", secret)

    fun createConversation(payload: MessagePayload, idempotencyKey: String, secret: String): HttpRequest =
        request("POST", "/conversations", secret, idempotencyKey = idempotencyKey, payload = payload)

    fun sendMessage(conversationId: String, payload: MessagePayload, idempotencyKey: String, secret: String): HttpRequest =
        request("POST", "/conversations/$conversationId/messages", secret, idempotencyKey = idempotencyKey, payload = payload)

    fun markRead(conversationId: String, secret: String): HttpRequest = request("POST", "/conversations/$conversationId/read", secret)

    fun rate(conversationId: String, rating: ConversationRating, secret: String): HttpRequest =
        request("POST", "/conversations/$conversationId/rating", secret, json = JSONObject().put("rating", rating.wire))

    /** [path] is the relative path from the server (attachment `url` or announcement `image_path`). */
    fun resource(path: String, secret: String): HttpRequest? {
        if (!path.startsWith("$BASE_PATH/") || path.contains("..")) return null
        return HttpRequest("GET", baseUrl + path, authHeaders(secret))
    }

    fun receipt(announcementId: String, kind: AnnouncementReceiptKind, secret: String): HttpRequest =
        request("POST", "/announcements/$announcementId/receipt", secret, json = JSONObject().put("kind", kind.wire))

    /** `environment` is only sent for `apns` tokens. */
    fun putPushToken(provider: String, token: String, environment: String?, announcements: Boolean?, secret: String): HttpRequest {
        val body = JSONObject().put("provider", provider).put("token", token)
        if (environment != null) body.put("environment", environment)
        if (announcements != null) body.put("announcements", announcements)
        return request("PUT", "/push-token", secret, json = body)
    }

    fun deletePushToken(secret: String): HttpRequest = request("DELETE", "/push-token", secret)

    fun deleteInstallation(secret: String): HttpRequest = request("DELETE", "/installation", secret)

    // MARK: Answers

    /** Throws [SupportError.Api] for every status outside 200..299. */
    fun check(response: HttpResponse) {
        if (response.status in 200..299) return
        throw error(response)
    }

    fun <T> decode(response: HttpResponse, read: (JSONObject) -> T): T {
        check(response)
        try {
            return read(SupportJson.obj(response.body))
        } catch (error: Exception) {
            throw SupportError.InvalidResponse("The answer of the server could not be read.")
        }
    }

    // MARK: Helpers

    private fun authHeaders(secret: String?): MutableMap<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["App-Key"] = appKey
        if (secret != null) {
            headers["X-Installation-Id"] = installationId
            headers["X-Installation-Secret"] = secret
        }
        headers["Accept-Language"] = language
        headers["Accept"] = "application/json"
        return headers
    }

    private fun request(
        method: String,
        path: String,
        authed: String?,
        json: JSONObject? = null,
        payload: MessagePayload? = null,
        idempotencyKey: String? = null,
        etag: String? = null
    ): HttpRequest {
        val headers = authHeaders(authed)
        if (idempotencyKey != null) headers["Idempotency-Key"] = idempotencyKey
        if (etag != null) headers["If-None-Match"] = etag
        var body: ByteArray? = null
        if (json != null) {
            headers["Content-Type"] = "application/json"
            body = json.toString().toByteArray(Charsets.UTF_8)
        } else if (payload != null) {
            if (payload.images.isEmpty()) {
                headers["Content-Type"] = "application/json"
                body = jsonBody(payload).toString().toByteArray(Charsets.UTF_8)
            } else {
                val form = MultipartForm()
                fill(form, payload)
                headers["Content-Type"] = form.contentType
                body = form.body()
            }
        }
        return HttpRequest(method, baseUrl + BASE_PATH + path, headers, body)
    }

    private fun jsonBody(payload: MessagePayload): JSONObject {
        val json = JSONObject().put("body", payload.body).put("diagnostics_consent", payload.diagnosticsConsent)
        payload.category?.let { json.put("category", it) }
        payload.subject?.takeIf { it.isNotEmpty() }?.let { json.put("subject", it) }
        payload.sessionId?.let { json.put("session_id", it) }
        payload.appVersion?.let { json.put("app_version", it) }
        // The app state is only ever sent with the user's consent.
        if (payload.diagnosticsConsent) payload.appState?.let { json.put("app_state", it) }
        return json
    }

    private fun fill(form: MultipartForm, payload: MessagePayload) {
        payload.category?.let { form.field("category", it) }
        payload.subject?.takeIf { it.isNotEmpty() }?.let { form.field("subject", it) }
        form.field("body", payload.body)
        form.field("diagnostics_consent", if (payload.diagnosticsConsent) "true" else "false")
        payload.sessionId?.let { form.field("session_id", it) }
        payload.appVersion?.let { form.field("app_version", it) }
        if (payload.diagnosticsConsent) payload.appState?.let { form.field("app_state", it.toString()) }
        payload.images.forEach { form.file("images[]", it.filename, it.contentType, it.data) }
    }

    companion object {
        const val BASE_PATH = "/api/v0/support"

        fun error(response: HttpResponse): SupportError {
            val parsed = try {
                JSONObject(String(response.body, Charsets.UTF_8))
            } catch (_: Exception) {
                null
            }
            val retryAfter = response.header("Retry-After")?.trim()?.toDoubleOrNull()
            return SupportError.Api(
                status = response.status,
                code = parsed?.optString("error")?.takeIf { it.isNotEmpty() } ?: "http_${response.status}",
                detail = parsed?.optString("detail")?.takeIf { it.isNotEmpty() } ?: "HTTP ${response.status}",
                retryAfterSeconds = retryAfter
            )
        }
    }
}

/** `multipart/form-data` writer. */
internal class MultipartForm {
    val boundary: String = "metriowl-${UUID.randomUUID()}"
    private val parts = ByteArrayOutputStream()

    val contentType: String get() = "multipart/form-data; boundary=$boundary"

    /** All parts followed by the closing boundary. */
    fun body(): ByteArray = parts.toByteArray() + "--$boundary--\r\n".toByteArray(Charsets.UTF_8)

    fun field(name: String, value: String) {
        write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n")
        write(value)
        write("\r\n")
    }

    fun file(name: String, filename: String, contentType: String, data: ByteArray) {
        write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$filename\"\r\nContent-Type: $contentType\r\n\r\n")
        parts.write(data)
        write("\r\n")
    }

    private fun write(text: String) = parts.write(text.toByteArray(Charsets.UTF_8))
}
