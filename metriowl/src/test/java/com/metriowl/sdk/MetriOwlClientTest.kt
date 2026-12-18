package com.metriowl.sdk

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MetriOwlClientTest {
    private var now = 1_796_810_400_000L

    private fun client(poster: FakePoster, installationId: String? = "inst-1234567", marker: File? = null, runner: BackgroundRunner = InlineRunner()) =
        MetriOwlClient("A-SH-KEY", "https://x.example", testEnv(), 60_000, installationId, poster, marker, { now }, runner)

    @Test
    fun everyEventCarriesTheInstallationIdAndTheHeaders() {
        val poster = FakePoster.status(200)
        val client = client(poster)
        client.trackEvent("hello", mapOf("n" to 1L))
        client.flushNow()
        val call = poster.calls.single()
        val event = JSONArray(call.body).getJSONObject(0)
        assertEquals("inst-1234567", event.getJSONObject("props").getString("installation_id"))
        assertEquals(1, event.getJSONObject("props").getInt("n"))
        assertEquals("A-SH-KEY", call.headers["App-Key"])
        assertEquals("application/json", call.headers["Content-Type"])
        assertEquals("Android/16 de", call.headers["User-Agent"])
        assertEquals("metriowl-kotlin@0.3.0", event.getJSONObject("systemProps").getString("sdkVersion"))
    }

    @Test
    fun anExplicitInstallationIdPropIsKept() {
        val poster = FakePoster.status(200)
        val client = client(poster)
        client.trackEvent("hello", mapOf("installation_id" to "mine-123456"))
        client.flushNow()
        assertEquals("mine-123456", JSONArray(poster.calls.single().body).getJSONObject(0).getJSONObject("props").getString("installation_id"))
    }

    @Test
    fun withoutAnInstallationIdEventsAreAnonymous() {
        val poster = FakePoster.status(200)
        val client = client(poster, installationId = null)
        client.trackEvent("hello", emptyMap())
        client.flushNow()
        assertFalse(JSONArray(poster.calls.single().body).getJSONObject(0).getJSONObject("props").has("installation_id"))
    }

    @Test
    fun installationIdIsSentUnlessTurnedOff() {
        assertTrue(InitOptions(host = "https://x.example").sendsInstallationId)
        assertFalse(InitOptions(host = "https://x.example", sendsInstallationId = false).sendsInstallationId)
    }

    @Test
    fun sessionIsDigitsAndRotatesAfterAnHourOfInactivity() {
        val client = client(FakePoster.status(200))
        val first = client.currentSessionId
        assertTrue(first.all { it.isDigit() })
        assertTrue(first.startsWith("1796810400"))
        now += 59 * 60 * 1000
        client.trackEvent("a", emptyMap())
        assertEquals(first, client.currentSessionId)
        now += 61 * 60 * 1000
        client.trackEvent("b", emptyMap())
        assertNotEquals(first, client.currentSessionId)
    }

    @Test
    fun fatalErrorLeavesTheMarkerAndIsSentRightAway() {
        val poster = FakePoster.status(202)
        val file = File(tempDir(), "marker.json")
        val client = client(poster, marker = file)
        client.trackError(IllegalStateException("boom"), fatal = true)
        val call = poster.calls.single()
        assertTrue(call.url.endsWith("/api/v0/error"))
        assertEquals("crash", JSONObject(call.body).getString("kind"))
        val marker = FatalErrorMarker.take(file)
        assertNotNull(marker)
        assertEquals(client.currentSessionId, marker!!.sessionId)
        assertTrue(marker.message.contains("boom"))
    }

    @Test
    fun handledErrorLeavesNoMarker() {
        val file = File(tempDir(), "marker.json")
        client(FakePoster.status(202), marker = file).trackError(RuntimeException("x"), fatal = false)
        assertNull(FatalErrorMarker.take(file))
    }

    @Test
    fun pollingFlushesPeriodicallyAndStopFlushesOnce() {
        val poster = FakePoster.status(200)
        val runner = InlineRunner()
        val client = client(poster, runner = runner)
        client.startPolling()
        assertEquals(60_000L, runner.period)
        client.trackEvent("a", emptyMap())
        runner.repeating!!.run()
        assertEquals(1, poster.calls.size)
        client.trackEvent("b", emptyMap())
        client.stopPolling()
        assertEquals(2, poster.calls.size)
        assertNull(runner.repeating)
    }
}
