package com.metriowl.sdk.support

/** Errors of the support client. Every failure the SDK reports is one of these. */
sealed class SupportError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** `MetriOwl.instance.initialize(...)` was not called (or tracking is disabled because of a bad key or host). */
    class NotConfigured : SupportError("MetriOwl is not initialized.")

    /**
     * The server answered with an error.
     *
     * @param code The machine readable code (`error` of the answer, for example `rate_limited`).
     * @param detail A text for people, in the language of the device.
     * @param retryAfterSeconds What `Retry-After` asked for.
     */
    class Api(val status: Int, override val code: String, val detail: String, val retryAfterSeconds: Double? = null) : SupportError(detail)

    /** No connection, timeout, TLS problem. */
    class Transport(message: String, cause: Throwable? = null) : SupportError(message, cause)

    /** The answer could not be read. */
    class InvalidResponse(message: String) : SupportError(message)

    /** The picture could not be read or re-encoded. */
    class InvalidImage : SupportError("The picture could not be read.")

    /** The secret or the queue could not be stored on the device. */
    class Storage(message: String, cause: Throwable? = null) : SupportError(message, cause)

    /** The server's machine readable code, if the server answered. */
    open val code: String? get() = null

    /** Whether repeating the same request later can succeed (no connection, 408, 429, 5xx). */
    val isRetryable: Boolean
        get() = when (this) {
            is Transport -> true
            is Api -> status == 408 || status == 429 || status >= 500
            else -> false
        }

    internal val retryAfter: Double? get() = (this as? Api)?.retryAfterSeconds

    internal val isInvalidInstallation: Boolean get() = code == "invalid_installation"
}
