package com.metriowl.sdk

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DispatcherTest {
    private fun event(n: Int) = Event(0, "1", "e$n", testEnv(), "v", emptyMap())
    private fun report(n: Int) = ErrorReport.build(RuntimeException("r$n"), false, "1", "v", testEnv())

    @Test
    fun eventsGoToTheBatchEndpointInBatchesOf25() {
        val poster = FakePoster.status(200)
        val dispatcher = EventDispatcher(poster, "https://x.example", mapOf("App-Key" to "A-SH-1"))
        (1..60).forEach { dispatcher.enqueue(event(it)) }
        dispatcher.flush()
        assertEquals(listOf(25, 25, 10), poster.calls.map { JSONArray(it.body).length() })
        assertTrue(poster.calls.all { it.url == "https://x.example/api/v0/events" })
        assertEquals("A-SH-1", poster.calls.first().headers["App-Key"])
        assertEquals(0, dispatcher.size)
    }

    @Test
    fun serverErrorsAreRetriedClientErrorsAreFinal() {
        val poster = FakePoster { _, _, _, index -> HttpPoster.Result(if (index == 0) 503 else 200, "") }
        val dispatcher = EventDispatcher(poster, "https://x.example", emptyMap())
        dispatcher.enqueue(event(1))
        dispatcher.flush()
        assertEquals(1, dispatcher.size)
        dispatcher.flush()
        assertEquals(0, dispatcher.size)

        val refusing = FakePoster.status(400)
        val final = EventDispatcher(refusing, "https://x.example", emptyMap())
        final.enqueue(event(1))
        final.flush()
        assertEquals(0, final.size)
        assertEquals(1, refusing.calls.size)
    }

    @Test
    fun networkErrorsKeepTheEventsInOrder() {
        val dispatcher = EventDispatcher(FakePoster.offline(), "https://x.example", emptyMap())
        dispatcher.enqueue(event(1))
        dispatcher.enqueue(event(2))
        dispatcher.flush()
        assertEquals(2, dispatcher.size)
        val poster = FakePoster.status(200)
        val again = EventDispatcher(poster, "https://x.example", emptyMap())
        again.enqueue(event(1))
        again.enqueue(event(2))
        again.flush()
        assertEquals(listOf("e1", "e2"), (0 until 2).map { JSONArray(poster.calls.single().body).getJSONObject(it).getString("eventName") })
    }

    @Test
    fun errorsAreSentOnePerRequestToTheErrorEndpoint() {
        val poster = FakePoster.status(202)
        val dispatcher = ErrorDispatcher(poster, "https://x.example", emptyMap())
        dispatcher.enqueue(report(1))
        dispatcher.enqueue(report(2))
        dispatcher.flush()
        assertEquals(2, poster.calls.size)
        assertTrue(poster.calls.all { it.url == "https://x.example/api/v0/error" })
        assertTrue(poster.calls.first().body.startsWith("{"))
    }

    @Test
    fun errorQuotaIsNeverRetriedButRateLimitIs() {
        val quota = ErrorDispatcher(FakePoster.status(403), "https://x.example", emptyMap())
        quota.enqueue(report(1))
        quota.flush()
        assertEquals(0, quota.size)

        for (status in listOf(408, 429, 500)) {
            val retry = ErrorDispatcher(FakePoster.status(status), "https://x.example", emptyMap())
            retry.enqueue(report(1))
            retry.flush()
            assertEquals("status $status", 1, retry.size)
        }

        val final = ErrorDispatcher(FakePoster.status(400), "https://x.example", emptyMap())
        final.enqueue(report(1))
        final.flush()
        assertEquals(0, final.size)
    }

    @Test
    fun errorQueueKeepsTheFirstOccurrences() {
        val dispatcher = ErrorDispatcher(FakePoster.offline(), "https://x.example", emptyMap())
        (1..40).forEach { dispatcher.enqueue(report(it)) }
        assertEquals(ErrorDispatcher.MAX_QUEUE, dispatcher.size)
    }
}
