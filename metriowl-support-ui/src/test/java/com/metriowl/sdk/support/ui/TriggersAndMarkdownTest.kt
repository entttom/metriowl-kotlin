package com.metriowl.sdk.support.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggersAndMarkdownTest {
    private val strong = 30f // about 3 g

    @Test
    fun threeStrongMovementsWithinTheWindowAreAShake() {
        val counter = ShakeCounter()
        assertFalse(counter.onSample(strong, 0f, 0f, 1000))
        assertFalse(counter.onSample(-strong, 0f, 0f, 1250))
        assertTrue(counter.onSample(strong, 0f, 0f, 1500))
    }

    @Test
    fun gravityAndGentleMovementAreNoShake() {
        val counter = ShakeCounter()
        for (t in 0..40) assertFalse(counter.onSample(0f, 9.8f, 0f, t * 100L))
        for (t in 0..40) assertFalse(counter.onSample(5f, 9.8f, 3f, 5000 + t * 100L))
    }

    @Test
    fun slowMovementsOutsideTheWindowDoNotAdd() {
        val counter = ShakeCounter()
        assertFalse(counter.onSample(strong, 0f, 0f, 0))
        assertFalse(counter.onSample(strong, 0f, 0f, 2000))
        assertFalse(counter.onSample(strong, 0f, 0f, 4000))
    }

    @Test
    fun oneMovementWithManySamplesCountsOnce() {
        val counter = ShakeCounter()
        for (t in 0..8) assertFalse(counter.onSample(strong, 0f, 0f, 1000L + t * 10))
    }

    @Test
    fun aShakeIsFollowedByAPause() {
        val counter = ShakeCounter()
        counter.onSample(strong, 0f, 0f, 1000)
        counter.onSample(strong, 0f, 0f, 1250)
        assertTrue(counter.onSample(strong, 0f, 0f, 1500))
        assertFalse(counter.onSample(strong, 0f, 0f, 1700))
        assertFalse(counter.onSample(strong, 0f, 0f, 1900))
        assertFalse(counter.onSample(strong, 0f, 0f, 2100))
    }

    @Test
    fun dragBecomesANormalizedRectangle() {
        val rect = dragToRect(Offset(50f, 40f), Offset(150f, 120f), Size(200f, 200f))!!
        assertEquals(0.25f, rect.left, 0.001f)
        assertEquals(0.2f, rect.top, 0.001f)
        assertEquals(0.75f, rect.right, 0.001f)
        assertEquals(0.6f, rect.bottom, 0.001f)
        // Dragging backwards and beyond the picture stays inside it.
        val back = dragToRect(Offset(300f, 300f), Offset(-20f, 100f), Size(200f, 200f))!!
        assertEquals(0f, back.left, 0.001f)
        assertEquals(1f, back.right, 0.001f)
        assertEquals(0.5f, back.top, 0.001f)
        assertNull(dragToRect(Offset(10f, 10f), Offset(11f, 11f), Size(200f, 200f)))
        assertNull(dragToRect(Offset(10f, 10f), Offset(100f, 100f), Size(0f, 0f)))
    }

    @Test
    fun markdownSpans() {
        val spans = InlineMarkdown.parse("Hello **bold** and *italic* with `code` and [link](https://example.com/x).")
        assertEquals(listOf("Hello ", "bold", " and ", "italic", " with ", "code", " and ", "link", "."), spans.map { it.text })
        assertEquals(InlineMarkdown.Style.Bold, spans[1].style)
        assertEquals(InlineMarkdown.Style.Italic, spans[3].style)
        assertEquals(InlineMarkdown.Style.Code, spans[5].style)
        assertEquals("https://example.com/x", spans[7].url)
    }

    @Test
    fun markdownKeepsUnclosedMarkersAndRejectsUnsafeLinks() {
        assertEquals("2 * 3 = 6 and **open", InlineMarkdown.parse("2 * 3 = 6 and **open").joinToString("") { it.text })
        val unsafe = InlineMarkdown.parse("[tap](javascript:alert(1))")
        assertTrue(unsafe.all { it.style == InlineMarkdown.Style.Plain })
        assertTrue(InlineMarkdown.parse("[a](http://a.example)").any { it.style == InlineMarkdown.Style.Link })
        assertNotNull(InlineMarkdown.parse(""))
        assertTrue(InlineMarkdown.parse("").isEmpty())
        assertTrue(InlineMarkdown.parse("snake_case_name").all { it.style == InlineMarkdown.Style.Plain })
    }
}
