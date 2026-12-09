package com.metriowl.sdk

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.ArrayDeque

/**
 * A queue of items that are sent in batches. [flush] runs on the caller's thread and is thread-safe; failed items
 * go back into the queue for the next flush.
 */
internal abstract class Dispatcher<T>(
    private val poster: HttpPoster,
    private val url: String,
    private val headers: Map<String, String>,
    private val maximumBatchSize: Int,
    private val maximumQueueSize: Int
) {
    private val lock = Object()
    private val queue = ArrayDeque<T>()

    val size: Int get() = synchronized(lock) { queue.size }

    fun enqueue(item: T) {
        synchronized(lock) {
            if (queue.size >= maximumQueueSize) {
                log("The queue is full. Dropping an item.")
                return
            }
            queue.addLast(item)
        }
    }

    /** Sends everything that waits, [maximumBatchSize] items per request. */
    fun flush() {
        val failed = ArrayList<T>()
        while (true) {
            val batch = synchronized(lock) {
                val items = ArrayList<T>()
                while (items.size < maximumBatchSize && queue.isNotEmpty()) items.add(queue.removeFirst())
                items
            }
            if (batch.isEmpty()) break
            if (!send(batch)) failed.addAll(batch)
        }
        if (failed.isNotEmpty()) {
            synchronized(lock) {
                // Failed items stay in front of newer ones.
                failed.asReversed().forEach { queue.addFirst(it) }
                while (queue.size > maximumQueueSize) queue.removeLast()
            }
        }
    }

    protected abstract fun body(items: List<T>): String

    /** Whether the server accepted the batch or refused it for good (true), or whether to try again later (false). */
    protected abstract fun shouldRetry(status: Int): Boolean

    private fun send(items: List<T>): Boolean {
        return try {
            val result = poster.post(url, headers, body(items))
            if (result.status < 300) return true
            val reason = "${result.status} ${result.text.take(200)}"
            if (shouldRetry(result.status)) {
                log("Failed to send ${items.size} item(s) because of $reason. Will retry later.")
                false
            } else {
                log("Failed to send ${items.size} item(s) because of $reason. Will not retry.")
                true
            }
        } catch (error: IOException) {
            log("Failed to send ${items.size} item(s). Reason: ${error.javaClass.simpleName}")
            false
        } catch (error: RuntimeException) {
            log("Failed to send ${items.size} item(s). Reason: ${error.javaClass.simpleName}")
            false
        }
    }

    private fun log(message: String) {
        println("MetriOwl: $message")
    }
}

/** Events go in batches of up to 25 to `/api/v0/events`; 5xx and network errors are retried, 4xx are final. */
internal class EventDispatcher(poster: HttpPoster, baseUrl: String, headers: Map<String, String>) :
    Dispatcher<Event>(poster, "$baseUrl/api/v0/events", headers, MAX_BATCH, MAX_QUEUE) {

    override fun body(items: List<Event>): String = JSONArray().also { array -> items.forEach { array.put(it.toJson()) } }.toString()

    override fun shouldRetry(status: Int): Boolean = status >= 500

    companion object {
        const val MAX_BATCH = 25
        const val MAX_QUEUE = 1000
    }
}

/**
 * Errors have their own dispatcher because the error endpoint takes a single object per request and has different retry
 * semantics: 408/429 must be retried, while 403 (daily error quota exhausted) must never be retried.
 */
internal class ErrorDispatcher(poster: HttpPoster, baseUrl: String, headers: Map<String, String>) :
    Dispatcher<ErrorReport>(poster, "$baseUrl/api/v0/error", headers, 1, MAX_QUEUE) {

    override fun body(items: List<ErrorReport>): String = items.first().toJson().toString()

    override fun shouldRetry(status: Int): Boolean = status != 403 && (status == 408 || status == 429 || status >= 500)

    companion object {
        /** New reports are dropped when full, so the first occurrences (closest to the root cause) are kept. */
        const val MAX_QUEUE = 25
    }
}

internal fun JSONObject.stringOrNull(key: String): String? = if (isNull(key)) null else optString(key)
