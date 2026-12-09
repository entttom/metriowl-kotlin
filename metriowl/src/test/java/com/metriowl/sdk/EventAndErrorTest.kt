package com.metriowl.sdk

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventAndErrorTest {
    @Test
    fun eventJsonHasTheAptabaseShape() {
        val event = Event(1_796_810_400_000, "176681040012345678", "level_finished", testEnv(), "metriowl-kotlin@0.1.1", mapOf("score" to 42L, "name" to "x"))
        val json = event.toJson()
        assertEquals("2026-12-09T10:00:00Z", json.getString("timestamp"))
        assertEquals("176681040012345678", json.getString("sessionId"))
        assertEquals("level_finished", json.getString("eventName"))
        val system = json.getJSONObject("systemProps")
        assertEquals("Android", system.getString("osName"))
        assertEquals("16", system.getString("osVersion"))
        assertEquals("de", system.getString("locale"))
        assertEquals("2.4.1", system.getString("appVersion"))
        assertEquals("7", system.getString("appBuildNumber"))
        assertEquals("metriowl-kotlin@0.1.1", system.getString("sdkVersion"))
        assertEquals("Pixel 9", system.getString("deviceModel"))
        assertFalse(system.getBoolean("isDebug"))
        assertEquals(42, json.getJSONObject("props").getInt("score"))
    }

    @Test
    fun propsAcceptStringsNumbersAndBooleansOnly() {
        val ok = Event.sanitizeProps(mapOf("a" to 1, "b" to 2L, "c" to 1.5, "d" to 2.5f, "e" to true, "f" to "x"))
        assertNotNull(ok)
        assertEquals(1L, ok!!["a"])
        assertEquals(2.5, ok["d"])
        assertNull(Event.sanitizeProps(mapOf("a" to listOf(1))))
        assertNull(Event.sanitizeProps(mapOf("a" to mapOf("b" to 1))))
        assertNull(Event.sanitizeProps(mapOf("a" to null)))
    }

    @Test
    fun errorReportIsFilledAndClamped() {
        val error = IllegalStateException("x".repeat(6000))
        val report = ErrorReport.build(error, fatal = true, sessionId = "s".repeat(200), sdkVersion = "v".repeat(100), env = testEnv(), timestampMillis = 1_796_810_400_000)
        assertEquals(ErrorReport.MAX_ERROR_MESSAGE, report.errorMessage.length)
        assertTrue(report.errorMessage.startsWith("Fatal java.lang.IllegalStateException: "))
        assertEquals("java.lang.IllegalStateException", report.errorType)
        assertEquals(100, report.sessionId.length.coerceAtMost(100))
        assertEquals(ErrorReport.MAX_SDK_VERSION, report.sdkVersion.length)
        assertEquals(ErrorSeverity.Fatal, report.severity)
        assertEquals(ErrorKind.Crash, report.kind)
        assertTrue(report.stackTrace!!.length <= ErrorReport.MAX_STACK_TRACE)
        val json = report.toJson()
        assertEquals("Android", json.getString("platform"))
        assertEquals("fatal", json.getString("severity"))
        assertEquals("crash", json.getString("kind"))
        assertEquals("2026-12-09T10:00:00Z", json.getString("timestamp"))
        assertEquals("Android", json.getString("osName"))
    }

    @Test
    fun handledErrorHasSeverityErrorAndNoPrefix() {
        val report = ErrorReport.build(RuntimeException(), fatal = false, sessionId = "1", sdkVersion = "v", env = testEnv())
        assertEquals("java.lang.RuntimeException: java.lang.RuntimeException", report.errorMessage)
        assertEquals("error", report.toJson().getString("severity"))
        assertEquals("handled", report.toJson().getString("kind"))
    }

    @Test
    fun emptyEnvironmentFieldsAreOmitted() {
        val report = ErrorReport.build(RuntimeException("x"), false, "1", "v", EnvironmentInfo())
        val json = report.toJson()
        assertFalse(json.has("osName"))
        assertFalse(json.has("appVersion"))
    }

    @Test
    fun stackTraceFollowsTheCauseChain() {
        val error = RuntimeException("outer", IllegalArgumentException("inner"))
        val stack = ErrorReport.stackTrace(error)
        assertTrue(stack.contains("Caused by: java.lang.IllegalArgumentException"))
        assertTrue(stack.lines().first().startsWith("at "))
    }

    @Test
    fun arrayOfEventsIsAJsonArray() {
        val dispatcher = EventDispatcher(FakePoster.status(200), "https://x.example", emptyMap())
        val body = dispatcherBody(dispatcher, listOf(Event(0, "1", "a", testEnv(), "v", emptyMap())))
        assertEquals(1, JSONArray(body).length())
        assertTrue(JSONObject(JSONArray(body).get(0).toString()).has("props"))
    }

    private fun dispatcherBody(dispatcher: EventDispatcher, items: List<Event>): String {
        val poster = FakePoster.status(200)
        val d = EventDispatcher(poster, "https://x.example", emptyMap())
        items.forEach { d.enqueue(it) }
        d.flush()
        return poster.calls.single().body
    }
}
