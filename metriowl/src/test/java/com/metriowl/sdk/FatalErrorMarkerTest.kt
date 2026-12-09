package com.metriowl.sdk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class FatalErrorMarkerTest {
    @Test
    fun recordAndTakeOnce() {
        val file = File(tempDir(), "m/last-fatal-error.json")
        FatalErrorMarker.record(file, "1765270800123456", "java.lang.IllegalStateException: boom", 42)
        val marker = FatalErrorMarker.take(file)
        assertEquals("1765270800123456", marker?.sessionId)
        assertEquals("java.lang.IllegalStateException: boom", marker?.message)
        assertEquals(42L, marker?.dateMillis)
        assertNull(FatalErrorMarker.take(file))
        assertFalse(file.exists())
    }

    @Test
    fun messageIsShortened() {
        val file = File(tempDir(), "marker.json")
        FatalErrorMarker.record(file, "s", "x".repeat(1000))
        assertEquals(300, FatalErrorMarker.take(file)?.message?.length)
    }

    @Test
    fun brokenFileIsIgnoredAndRemoved() {
        val file = File(tempDir(), "marker.json")
        file.writeText("{not json")
        assertNull(FatalErrorMarker.take(file))
        assertFalse(file.exists())
    }
}
