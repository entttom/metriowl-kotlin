package com.metriowl.sdk.support

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Growing waiting time after failures, with the server's `Retry-After` as a lower bound. */
data class Backoff(val baseSeconds: Double, val maximumSeconds: Double, val factor: Double = 2.0) {
    /**
     * Waiting time in seconds after [failures] failures in a row (0 failures: the base).
     *
     * @param retryAfter What the server asked for, in seconds.
     * @param jitter A value in 0..1; 0.5 keeps the nominal delay, so tests can be exact. Real use passes a random value.
     */
    fun delay(failures: Int, retryAfter: Double? = null, jitter: Double = 0.5): Double {
        val nominal = min(maximumSeconds, baseSeconds * factor.pow(max(0, failures).toDouble()))
        // Plus or minus 10 % so that many devices do not come back at the same second.
        val spread = 1 + (jitter - 0.5) * 0.2
        val delay = min(maximumSeconds, nominal * spread)
        return if (retryAfter != null) max(delay, retryAfter) else delay
    }

    companion object {
        /** Polling while a chat is open: every 45 seconds, up to 10 minutes after failures. */
        val chat = Backoff(45.0, 600.0)

        /** Retrying queued messages: 5 seconds up to 15 minutes. */
        val outbox = Backoff(5.0, 900.0)
    }
}
