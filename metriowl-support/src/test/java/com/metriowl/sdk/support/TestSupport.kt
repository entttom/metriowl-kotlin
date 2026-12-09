package com.metriowl.sdk.support

import com.metriowl.sdk.MetriOwlConfiguration
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** A recorded request/response pair of the server's protocol tests (docs/SUPPORT_PROTOCOL.md). */
class Fixture(val name: String, val json: JSONObject) {
    val request: JSONObject get() = json.getJSONObject("request")
    val response: JSONObject get() = json.getJSONObject("response")
    val method: String get() = request.getString("method")
    val path: String get() = request.getString("path")
    val requestHeaders: Map<String, String>
        get() = request.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } } ?: emptyMap()
    val requestBody: JSONObject? get() = request.optJSONObject("body")
    val status: Int get() = response.getInt("status")
    val responseHeaders: Map<String, String>
        get() = response.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } } ?: emptyMap()
    val hasResponseBody: Boolean get() = response.has("body")
    val responseData: ByteArray get() = if (response.has("body")) response.get("body").toString().toByteArray() else ByteArray(0)

    /** The answer as the transport would deliver it: placeholders for headers like ETag and Retry-After are filled. */
    fun httpResponse(): HttpResponse {
        val headers = HashMap<String, String>()
        responseHeaders.forEach { (key, value) -> headers[key] = if (value == "<present>") "\"etag-value-0123456789\"" else value }
        if (headers.containsKey("retry-after")) headers["retry-after"] = "37"
        return HttpResponse(status, headers, responseData)
    }

    companion object {
        fun load(name: String): Fixture {
            val stream = Fixture::class.java.classLoader!!.getResourceAsStream("support_protocol/$name.json")
                ?: throw IllegalStateException("Fixture $name missing")
            return Fixture(name, JSONObject(stream.bufferedReader().use { it.readText() }))
        }

        fun all(): List<Fixture> {
            val names = (1..24).map { it }.flatMap { n ->
                val dir = File(Fixture::class.java.classLoader!!.getResource("support_protocol")!!.toURI())
                dir.listFiles { f -> f.name.startsWith("%02d_".format(n)) && f.extension == "json" }!!.map { it.nameWithoutExtension }
            }
            return names.sorted().map(::load)
        }
    }
}

object Placeholders {
    const val appKey = "A-SH-TESTKEYTESTKEYTESTKEY"
    const val installation = "sdk-demo-installation-01"
    const val secret = "EXAMPLE-INSTALLATION-SECRET-0123456789ab"
    const val conversation = "00000000-0000-4000-8000-000000000001"
    const val announcement = "00000000-0000-4000-8000-000000000001"
    const val etag = "\"abcdefghijklmnopqrstuv\""
    const val apnsToken = "abababababababababababababababababababababababababababababababab"
    const val fcmToken = "fcm-token-0123456789:APA91bEXAMPLE_token-value.0123456789"

    fun replace(text: String): String = text.replace("{app_key}", appKey).replace("{installation_id}", installation)
        .replace("{installation_secret}", secret).replace("{conversation_id}", conversation)
        .replace("{announcement_id}", announcement).replace("{etag}", etag).replace("{apns_token}", apnsToken)
}

/** Answers requests from a script and records them. */
class FakeTransport(private val handler: (HttpRequest, Int) -> HttpResponse) : HttpTransport {
    val requests = CopyOnWriteArrayList<HttpRequest>()

    fun requests(pathSuffix: String): List<HttpRequest> = requests.filter { it.path.endsWith(pathSuffix) }

    override suspend fun send(request: HttpRequest): HttpResponse {
        val index = requests.size
        requests.add(request)
        return handler(request, index)
    }

    companion object {
        fun json(status: Int, body: Any, headers: Map<String, String> = emptyMap()) =
            HttpResponse(status, headers + mapOf("Content-Type" to "application/json"), body.toString().toByteArray())

        fun offline(): HttpResponse = throw SupportError.Transport("offline")

        fun fixture(name: String): HttpResponse = Fixture.load(name).httpResponse()
    }
}

class TestClock(var now: Instant = Instant.parse("2026-12-09T10:00:00Z")) {
    fun advance(seconds: Long) { now = now.plusSeconds(seconds) }
}

internal val testConfiguration = MetriOwlConfiguration(
    appKey = Placeholders.appKey, baseUrl = "https://app.metriowl.example", installationId = Placeholders.installation,
    appVersion = "2.4.1", appBuildNumber = "7", locale = "en"
)

internal class TestCenter(val center: SupportCenter, val storage: SupportStorage, val secrets: InMemorySecretStore, val directory: File)

internal fun makeCenter(
    transport: HttpTransport,
    secrets: InMemorySecretStore = InMemorySecretStore(),
    directory: File = Files.createTempDirectory("metriowl-support").toFile().also { it.deleteOnExit() },
    clock: TestClock = TestClock(),
    configured: Boolean = true
): TestCenter {
    val storage = SupportStorage(directory)
    val center = SupportCenter(
        transport = transport, secretsProvider = { secrets }, storageProvider = { storage },
        configurationProvider = { if (configured) testConfiguration else null },
        sessionProvider = { "1765270800123456" }, languageProvider = { "en" }, clock = { clock.now },
        random = { 0.5 }
    )
    return TestCenter(center, storage, secrets, directory)
}

/** The registration answer plus whatever [rest] answers. */
internal fun scripted(rest: (HttpRequest, Int) -> HttpResponse): FakeTransport = FakeTransport { request, index ->
    if (request.path.endsWith("/register")) FakeTransport.fixture("01_register") else rest(request, index)
}

internal fun jsonArray(vararg items: Any) = JSONArray(items.toList())
