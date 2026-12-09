package com.metriowl.sdk

import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One usage event in the shape of `POST /api/v0/events`. */
internal data class Event(
    val timestampMillis: Long,
    val sessionId: String,
    val eventName: String,
    val systemProps: EnvironmentInfo,
    val sdkVersion: String,
    val props: Map<String, Any>
) {
    fun toJson(): JSONObject = JSONObject()
        .put("timestamp", formatTimestamp(timestampMillis))
        .put("sessionId", sessionId)
        .put("eventName", eventName)
        .put(
            "systemProps",
            JSONObject()
                .put("isDebug", systemProps.isDebug)
                .put("locale", systemProps.locale)
                .put("osName", systemProps.osName)
                .put("osVersion", systemProps.osVersion)
                .put("appVersion", systemProps.appVersion)
                .put("appBuildNumber", systemProps.appBuildNumber)
                .put("sdkVersion", sdkVersion)
                .put("deviceModel", systemProps.deviceModel)
        )
        .put("props", JSONObject().also { json -> props.forEach { (key, value) -> json.put(key, value) } })

    companion object {
        /** `yyyy-MM-dd'T'HH:mm:ss'Z'` in UTC, the format of the Aptabase protocol. */
        fun formatTimestamp(millis: Long): String {
            val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            formatter.timeZone = TimeZone.getTimeZone("UTC")
            return formatter.format(Date(millis))
        }

        /**
         * Keeps strings, numbers and booleans. Anything else is not accepted by the server, so the whole event is
         * dropped (returns null), as the other SDKs do.
         */
        fun sanitizeProps(props: Map<String, Any?>): Map<String, Any>? {
            val result = LinkedHashMap<String, Any>()
            for ((key, value) in props) {
                result[key] = when (value) {
                    is String, is Boolean -> value
                    is Int, is Long, is Short, is Byte -> (value as Number).toLong()
                    is Double, is Float -> (value as Number).toDouble()
                    else -> return null
                }
            }
            return result
        }
    }
}
