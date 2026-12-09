package com.metriowl.sdk.support

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/** Parsers are fed with `response.body` and the requests the SDK builds are compared to `request` of the recorded protocol files. */
class ProtocolFixtureTest {
    private val api = SupportApi("https://app.metriowl.example", Placeholders.appKey, Placeholders.installation, "en")

    @Test
    fun allTwentyFourFixturesAreCopied() {
        assertEquals(24, Fixture.all().size)
    }

    // MARK: Responses

    @Test
    fun responsesDecode() {
        for (fixture in Fixture.all()) {
            if (fixture.status >= 300 || !fixture.hasResponseBody) continue
            val json = JSONObject(String(fixture.responseData))
            when (fixture.name) {
                "01_register" -> {
                    val value = SupportJson.registration(json)
                    assertEquals("sdk-demo-installation-01", value.installationId)
                    assertTrue(value.secret.isNotEmpty())
                }
                "02_state_empty", "03_state_with_unread_and_announcement" -> {
                    val state = SupportJson.state(json)
                    if (fixture.name.startsWith("03")) {
                        assertEquals(1, state.unread)
                        assertEquals(ConversationStatus.WaitingForUser, state.conversations.first().status)
                        assertEquals(ConversationCategory.Bug, state.conversations.first().category)
                        assertEquals("few_hours", state.expectedResponse)
                        assertEquals(1, state.announcements.size)
                        assertEquals("Open settings", state.announcements.first().cta?.label)
                        assertNotNull(state.announcements.first().imagePath)
                        assertTrue(state.settings.shakeEnabled)
                        assertEquals("Wir sind bis Montag nicht da.", state.awayText)
                    } else {
                        assertEquals(0, state.unread)
                        assertTrue(state.announcements.isEmpty())
                    }
                }
                "05_conversation_create", "06_conversation_create_with_image", "08_conversation_get" -> {
                    val conversation = SupportJson.conversation(json)
                    assertFalse(conversation.messages.isEmpty())
                    assertEquals(MessageAuthor.User, conversation.messages.first().author)
                    if (fixture.name.startsWith("06")) assertEquals("image/jpeg", conversation.messages.first().attachments.first().contentType)
                    if (fixture.name.startsWith("08")) {
                        assertEquals(MessageAuthor.Team, conversation.messages.last().author)
                        assertEquals(1, conversation.unread)
                        assertTrue(conversation.messages.last().attachments.first().url.startsWith("/api/v0/support/attachments/"))
                    }
                }
                "07_conversation_list" -> {
                    val list = SupportJson.conversationList(json)
                    assertEquals("We are looking into it.", list.first().preview)
                    assertEquals(Instant.parse("2026-12-09T10:00:00.000000Z"), list.first().lastMessageAt)
                }
                "09_message_send" -> assertEquals(ConversationStatus.Open, SupportJson.sentMessage(json).conversationStatus)
                "10_conversation_read" -> assertEquals(0, SupportJson.read(json).unread)
                "11_conversation_rating" -> assertEquals(ConversationRating.Helpful, SupportJson.rating(json).rating)
                "12_announcement_receipt" -> assertTrue(SupportJson.receipt(json).recorded)
                "13_push_token_put" -> assertEquals("apns", json.getString("provider"))
                else -> fail("unhandled fixture ${fixture.name}")
            }
        }
    }

    @Test
    fun datesWithMicrosecondsAndWithoutFractionParse() {
        assertEquals(1_796_810_400L, SupportJson.parseDate("2026-12-09T10:00:00.000000Z")?.epochSecond)
        assertEquals(1_796_810_400L, SupportJson.parseDate("2026-12-09T10:00:00Z")?.epochSecond)
        assertNotNull(SupportJson.parseDate("2026-12-09T10:00:00.123456Z"))
        assertNull(SupportJson.parseDate("yesterday"))
    }

    @Test
    fun unknownValuesAndFieldsAreTolerated() {
        val json = JSONObject(
            """{"id":"x","category":"future_kind","subject":null,"status":"snoozed","rating":"meh","created_at":"2026-12-09T10:00:00.000000Z",
            "last_message_at":"2026-12-09T10:00:00.000000Z","unread":0,"preview":null,"new_field":{"a":1}}"""
        )
        val conversation = SupportJson.conversation(json)
        assertEquals(ConversationCategory.of("future_kind"), conversation.category)
        assertFalse(conversation.category.isKnown)
        assertEquals(ConversationStatus.of("snoozed"), conversation.status)
        assertNull(conversation.rating)
        assertNull(conversation.subject)
        assertEquals(emptyList<Message>(), conversation.messages)
    }

    @Test
    fun stateDefaultsWhenFieldsAreMissing() {
        val state = SupportJson.state(JSONObject("{}"))
        assertEquals(SupportState(), state)
    }

    @Test
    fun errorFixturesMapToErrors() {
        for (fixture in Fixture.all().filter { it.status >= 400 }) {
            try {
                api.check(fixture.httpResponse())
                fail("${fixture.name} must throw")
            } catch (error: SupportError.Api) {
                assertEquals(fixture.status, error.status)
                assertEquals(fixture.response.getJSONObject("body").getString("error"), error.code)
                assertTrue(error.detail.isNotEmpty())
                assertEquals(if (fixture.status == 429) 37.0 else null, error.retryAfterSeconds)
            }
        }
    }

    @Test
    fun retryabilityOfErrors() {
        fun error(status: Int, code: String = "x") = SupportError.Api(status, code, "")
        assertTrue(error(429).isRetryable)
        assertTrue(error(500).isRetryable)
        assertTrue(error(503).isRetryable)
        assertTrue(error(408).isRetryable)
        assertTrue(SupportError.Transport("offline").isRetryable)
        assertFalse(error(422).isRetryable)
        assertFalse(error(404).isRetryable)
        assertFalse(error(401).isRetryable)
        assertFalse(SupportError.InvalidImage().isRetryable)
        assertTrue(error(401, "invalid_installation").isInvalidInstallation)
        assertEquals("rate_limited", error(429, "rate_limited").code)
        assertNull(SupportError.NotConfigured().code)
    }

    @Test
    fun nonJsonErrorBodiesStillGiveATypedError() {
        val error = SupportApi.error(HttpResponse(502, emptyMap(), "<html>bad gateway</html>".toByteArray())) as SupportError.Api
        assertEquals("http_502", error.code)
        assertTrue(error.isRetryable)
    }

    @Test
    fun invalidResponseIsTyped() {
        try {
            api.decode(HttpResponse(200, emptyMap(), "nope".toByteArray()), SupportJson::state)
            fail()
        } catch (error: SupportError.InvalidResponse) {
            assertTrue(error.message!!.isNotEmpty())
        }
    }

    // MARK: Requests

    private fun assertMatches(request: HttpRequest, fixture: Fixture) {
        assertEquals(fixture.name, fixture.method, request.method)
        assertEquals(fixture.name, Placeholders.replace(fixture.path), request.path)
        for ((key, value) in fixture.requestHeaders) {
            assertEquals("${fixture.name} header $key", Placeholders.replace(value), request.header(key))
        }
    }

    private fun jsonBody(request: HttpRequest) = JSONObject(String(request.body!!))

    private fun assertSubset(expected: JSONObject, actual: JSONObject, name: String) {
        for (key in expected.keys()) {
            assertEquals("$name field $key", expected.get(key).toString(), actual.get(key).toString())
        }
    }

    @Test
    fun registerRequest() {
        val fixture = Fixture.load("01_register")
        val request = api.register("android")
        assertMatches(request, fixture)
        assertNull(request.header("X-Installation-Secret"))
        val body = jsonBody(request)
        assertEquals(Placeholders.installation, body.getString("installation_id"))
        assertEquals("android", body.getString("platform"))
        assertEquals("en", body.getString("locale"))
    }

    @Test
    fun stateRequests() {
        assertMatches(api.state(Placeholders.secret, null), Fixture.load("02_state_empty"))
        val request = api.state(Placeholders.secret, Placeholders.etag)
        assertMatches(request, Fixture.load("04_state_not_modified"))
        assertNull(api.state(Placeholders.secret, null).header("If-None-Match"))
    }

    @Test
    fun conversationRequests() {
        assertMatches(api.conversations(Placeholders.secret), Fixture.load("07_conversation_list"))
        assertMatches(api.conversation(Placeholders.conversation, Placeholders.secret), Fixture.load("08_conversation_get"))
        assertMatches(api.markRead(Placeholders.conversation, Placeholders.secret), Fixture.load("10_conversation_read"))
        val rating = Fixture.load("11_conversation_rating")
        val request = api.rate(Placeholders.conversation, ConversationRating.Helpful, Placeholders.secret)
        assertMatches(request, rating)
        assertSubset(rating.requestBody!!, jsonBody(request), rating.name)
        assertMatches(api.conversation("00000000-0000-4000-8000-000000000000", Placeholders.secret), Fixture.load("19_error_not_found"))
    }

    private fun payload(body: JSONObject) = MessagePayload(
        category = body.optString("category").ifEmpty { null }, subject = body.optString("subject").ifEmpty { null },
        body = body.optString("body"), diagnosticsConsent = body.optBoolean("diagnostics_consent"),
        sessionId = body.optString("session_id").ifEmpty { null }, appVersion = body.optString("app_version").ifEmpty { null },
        appState = body.optJSONObject("app_state")
    )

    @Test
    fun createConversationRequestsMatchTheRecordedOnes() {
        for (name in listOf("05_conversation_create", "20_error_message_required", "21_error_invalid_category")) {
            val fixture = Fixture.load(name)
            val localized = SupportApi("https://app.metriowl.example", Placeholders.appKey, Placeholders.installation, fixture.requestHeaders["Accept-Language"] ?: "en")
            val request = localized.createConversation(payload(fixture.requestBody!!), fixture.requestHeaders["Idempotency-Key"] ?: "k", Placeholders.secret)
            assertMatches(request, fixture)
            assertSubset(fixture.requestBody!!, jsonBody(request), name)
        }
    }

    @Test
    fun messageRequestMatchesTheRecordedOne() {
        for (name in listOf("09_message_send", "23_error_rate_limited")) {
            val fixture = Fixture.load(name)
            val request = api.sendMessage(Placeholders.conversation, payload(fixture.requestBody!!), fixture.requestHeaders["Idempotency-Key"] ?: "k", Placeholders.secret)
            assertMatches(request, fixture)
            assertSubset(fixture.requestBody!!, jsonBody(request), name)
        }
    }

    @Test
    fun appStateIsOnlySentWithConsent() {
        val state = JSONObject().put("screen", "settings")
        var p = MessagePayload("bug", null, "x", diagnosticsConsent = false, appState = state)
        assertFalse(jsonBody(api.createConversation(p, "k", "s")).has("app_state"))
        p = MessagePayload("bug", null, "x", diagnosticsConsent = true, appState = state)
        assertTrue(jsonBody(api.createConversation(p, "k", "s")).has("app_state"))
    }

    @Test
    fun multipartRequestWithImageMatchesTheRecordedOne() {
        val fixture = Fixture.load("06_conversation_create_with_image")
        val multipart = fixture.request.getJSONObject("multipart")
        val fields = multipart.getJSONObject("fields")
        val file = multipart.getJSONArray("files").getJSONObject(0)
        val p = MessagePayload(
            category = fields.getString("category"), subject = fields.getString("subject"), body = fields.getString("body"),
            diagnosticsConsent = fields.getString("diagnostics_consent") == "true",
            images = listOf(PreparedImage(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()), file.getString("content_type"), "image-1.jpg"))
        )
        val request = api.createConversation(p, fixture.requestHeaders.getValue("Idempotency-Key"), Placeholders.secret)
        assertMatches(request, fixture)

        val contentType = request.header("Content-Type")!!
        assertTrue(contentType.startsWith("multipart/form-data; boundary="))
        val boundary = contentType.removePrefix("multipart/form-data; boundary=")
        val body = String(request.body!!, Charsets.ISO_8859_1)
        assertTrue(body.endsWith("--$boundary--\r\n"))
        for (name in fields.keys()) {
            assertTrue("field $name", body.contains("name=\"$name\"\r\n\r\n${fields.getString(name)}\r\n"))
        }
        assertTrue(body.contains("name=\"${file.getString("field")}\"; filename=\""))
        assertTrue(body.contains("Content-Type: image/jpeg"))
    }

    @Test
    fun receiptAndPushRequests() {
        val receipt = Fixture.load("12_announcement_receipt")
        val receiptRequest = api.receipt(Placeholders.announcement, AnnouncementReceiptKind.Shown, Placeholders.secret)
        assertMatches(receiptRequest, receipt)
        assertSubset(receipt.requestBody!!, jsonBody(receiptRequest), receipt.name)

        // The recorded request is the APNs one; the Android SDK sends the same fields for provider "fcm" (no environment).
        val put = Fixture.load("13_push_token_put")
        val apns = api.putPushToken("apns", Placeholders.apnsToken, "production", true, Placeholders.secret)
        assertMatches(apns, put)
        val expected = put.requestBody!!
        expected.put("token", Placeholders.apnsToken)
        assertSubset(expected, jsonBody(apns), put.name)

        val fcm = jsonBody(api.putPushToken("fcm", Placeholders.fcmToken, null, null, Placeholders.secret))
        assertEquals("fcm", fcm.getString("provider"))
        assertEquals(Placeholders.fcmToken, fcm.getString("token"))
        assertFalse(fcm.has("announcements"))
        assertFalse(fcm.has("environment"))
        assertTrue(jsonBody(api.putPushToken("fcm", Placeholders.fcmToken, null, false, "s")).has("announcements"))

        assertMatches(api.deletePushToken(Placeholders.secret), Fixture.load("14_push_token_delete"))
        assertMatches(api.deleteInstallation(Placeholders.secret), Fixture.load("15_installation_delete"))
    }

    @Test
    fun missingHeadersFixtureShowsWhyTheAppKeyIsAlwaysSent() {
        val fixture = Fixture.load("16_error_missing_app_key")
        assertTrue(fixture.requestHeaders.isEmpty())
        assertEquals(Placeholders.appKey, api.conversations("s").header("App-Key"))
    }

    @Test
    fun everyAuthenticatedRequestCarriesTheThreeAuthHeaders() {
        val requests = listOf(
            api.state("s", null), api.conversations("s"), api.conversation("c", "s"), api.markRead("c", "s"),
            api.deletePushToken("s"), api.deleteInstallation("s"), api.resource("/api/v0/support/attachments/a", "s")!!
        )
        for (request in requests) {
            assertEquals(Placeholders.appKey, request.header("app-key"))
            assertEquals(Placeholders.installation, request.header("x-installation-id"))
            assertEquals("s", request.header("X-INSTALLATION-SECRET"))
            assertEquals("en", request.header("Accept-Language"))
        }
    }

    @Test
    fun resourcePathsAreRestrictedToTheSupportArea() {
        assertNotNull(api.resource("/api/v0/support/attachments/abc", "s"))
        assertNotNull(api.resource("/api/v0/support/announcements/abc/image", "s"))
        assertNull(api.resource("https://evil.example/x", "s"))
        assertNull(api.resource("/api/v1/other", "s"))
        assertNull(api.resource("/api/v0/support/../../x", "s"))
    }

    @Test
    fun backoff() {
        val backoff = Backoff(45.0, 600.0)
        assertEquals(45.0, backoff.delay(0), 0.001)
        assertEquals(90.0, backoff.delay(1), 0.001)
        assertEquals(180.0, backoff.delay(2), 0.001)
        assertEquals(600.0, backoff.delay(10), 0.001)
        assertEquals(120.0, backoff.delay(0, retryAfter = 120.0), 0.001)
        assertEquals(360.0, backoff.delay(3, retryAfter = 10.0), 0.001)
        assertEquals(45 * 0.9, backoff.delay(0, jitter = 0.0), 0.001)
        assertEquals(45 * 1.1, backoff.delay(0, jitter = 1.0), 0.001)
    }
}
