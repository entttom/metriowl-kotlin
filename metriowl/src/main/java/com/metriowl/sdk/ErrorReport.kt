package com.metriowl.sdk

import org.json.JSONObject

/** Severity of a reported error: `fatal` for errors the app cannot recover from, otherwise `error`. */
internal enum class ErrorSeverity(val wire: String) { Fatal("fatal"), Error("error") }

/**
 * How an error was captured. The SDK produces `handled` (manual `trackError`) and `crash` (manual `trackError` with
 * `fatal = true`, or the uncaught exception marker). `unhandled` and `taskException` are part of the server contract.
 */
internal enum class ErrorKind(val wire: String) { Crash("crash"), Unhandled("unhandled"), TaskException("taskException"), Handled("handled") }

/** An error report sent to `POST /api/v0/error` (one object per request). */
internal data class ErrorReport(
    val errorMessage: String,
    val errorType: String,
    val stackTrace: String?,
    val timestampMillis: Long,
    val sessionId: String,
    val platform: String,
    val osName: String?,
    val osVersion: String?,
    val appVersion: String?,
    val sdkVersion: String,
    val severity: ErrorSeverity,
    val kind: ErrorKind,
    val isDebug: Boolean
) {
    fun toJson(): JSONObject = JSONObject()
        .put("errorMessage", errorMessage)
        .put("errorType", errorType)
        .apply { if (stackTrace != null) put("stackTrace", stackTrace) }
        .put("timestamp", Event.formatTimestamp(timestampMillis))
        .put("sessionId", sessionId)
        .put("platform", platform)
        .apply {
            if (osName != null) put("osName", osName)
            if (osVersion != null) put("osVersion", osVersion)
            if (appVersion != null) put("appVersion", appVersion)
        }
        .put("sdkVersion", sdkVersion)
        .put("severity", severity.wire)
        .put("kind", kind.wire)
        .put("isDebug", isDebug)

    companion object {
        // Field limits enforced by the error ingestion endpoint. Exceeding any of them rejects the whole report with
        // 400, so values are truncated at capture time.
        const val MAX_ERROR_MESSAGE = 5000
        const val MAX_ERROR_TYPE = 100
        const val MAX_STACK_TRACE = 10000
        const val MAX_PLATFORM = 30
        const val MAX_OS_NAME = 30
        const val MAX_OS_VERSION = 100
        const val MAX_APP_VERSION = 50
        const val MAX_SDK_VERSION = 40
        const val MAX_SESSION_ID = 100

        /** Identifies the SDK platform server-side. */
        const val PLATFORM = "Android"

        fun build(
            error: Throwable,
            fatal: Boolean,
            sessionId: String,
            sdkVersion: String,
            env: EnvironmentInfo,
            timestampMillis: Long = System.currentTimeMillis()
        ): ErrorReport {
            val typeName = error.javaClass.name
            val message = error.message?.takeIf { it.isNotBlank() } ?: typeName
            val prefix = if (fatal) "Fatal " else ""
            val stack = stackTrace(error)
            return ErrorReport(
                errorMessage = truncate("$prefix$typeName: $message", MAX_ERROR_MESSAGE),
                errorType = truncate(typeName, MAX_ERROR_TYPE),
                stackTrace = stack.takeIf { it.isNotEmpty() }?.let { truncate(it, MAX_STACK_TRACE) },
                timestampMillis = timestampMillis,
                sessionId = truncate(sessionId, MAX_SESSION_ID),
                platform = PLATFORM,
                osName = truncateOptional(env.osName, MAX_OS_NAME),
                osVersion = truncateOptional(env.osVersion, MAX_OS_VERSION),
                appVersion = truncateOptional(env.appVersion, MAX_APP_VERSION),
                sdkVersion = truncate(sdkVersion, MAX_SDK_VERSION),
                severity = if (fatal) ErrorSeverity.Fatal else ErrorSeverity.Error,
                kind = if (fatal) ErrorKind.Crash else ErrorKind.Handled,
                isDebug = env.isDebug
            )
        }

        /** One frame per line, `Caused by:` chains included, without the exception message of the first line. */
        fun stackTrace(error: Throwable): String {
            val lines = ArrayList<String>()
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 5) {
                if (depth > 0) lines.add("Caused by: ${current.javaClass.name}")
                current.stackTrace.forEach { lines.add("at $it") }
                current = current.cause?.takeIf { it !== current }
                depth++
            }
            return lines.joinToString("\n")
        }

        private fun truncate(value: String, max: Int): String = if (value.length > max) value.substring(0, max) else value

        private fun truncateOptional(value: String, max: Int): String? = if (value.isEmpty()) null else truncate(value, max)
    }
}
