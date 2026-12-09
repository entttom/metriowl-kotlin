package com.metriowl.sdk

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * A note the SDK leaves when the last run ended with a fatal error, so that the next start can offer to describe what
 * happened (see `metriowl-support-ui`). The note holds the analytics session of that run: the server connects the new
 * conversation to the errors of that session.
 */
data class FatalErrorMarker(val sessionId: String, val message: String, val dateMillis: Long) {
    companion object {
        private const val MAX_MESSAGE = 300

        /** The default location, in the folder Android does not back up. */
        @JvmStatic
        fun defaultFile(context: Context): File = File(File(context.noBackupFilesDir, "MetriOwl"), "last-fatal-error.json")

        /** Writes the note. Synchronous and small, because it may run while the app is going down. */
        @JvmStatic
        fun record(file: File, sessionId: String, message: String, dateMillis: Long = System.currentTimeMillis()) {
            try {
                file.parentFile?.mkdirs()
                val json = JSONObject()
                    .put("sessionId", sessionId)
                    .put("message", message.take(MAX_MESSAGE))
                    .put("date", dateMillis)
                file.writeText(json.toString())
            } catch (_: Exception) {
                // Nothing more to do while crashing.
            }
        }

        /** Reads and removes the note: it is offered once. */
        @JvmStatic
        fun take(file: File): FatalErrorMarker? {
            try {
                if (!file.exists()) return null
                val json = JSONObject(file.readText())
                return FatalErrorMarker(json.optString("sessionId"), json.optString("message"), json.optLong("date"))
            } catch (_: Exception) {
                return null
            } finally {
                file.delete()
            }
        }
    }
}
