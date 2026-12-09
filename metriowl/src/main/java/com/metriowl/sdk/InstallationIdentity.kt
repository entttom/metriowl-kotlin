package com.metriowl.sdk

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * The random id of this installation.
 *
 * MetriOwl counts installations, not people. The id is generated once, stored in a file that Android does not back up
 * (`noBackupFilesDir`) and never derived from device data. The file is the one the MetriOwl integration guide
 * recommended for the Aptabase SDK wrapper (`noBackupFilesDir/analytics-installation-id`), so an app that switches from
 * the Aptabase SDK keeps counting the same installation: no gap, no duplicate user.
 */
object InstallationIdentity {
    /** Name of the file in `noBackupFilesDir`. */
    const val FILE_NAME = "analytics-installation-id"

    /** Whether the server accepts the id: 8 to 64 characters of `A-Z a-z 0-9 _ -`. */
    @JvmStatic
    fun isValid(id: String): Boolean {
        if (id.length !in 8..64) return false
        return id.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it == '_' || it == '-' }
    }

    /** The default location of the id file. */
    @JvmStatic
    fun defaultFile(context: Context): File = File(context.noBackupFilesDir, FILE_NAME)

    /**
     * Reads the stored id (from the Aptabase wrapper or from an earlier MetriOwl run) or creates and stores a new one.
     *
     * @param file The id file. Defaults to [defaultFile].
     * @param override An id the app passes explicitly; it wins and is stored.
     */
    @JvmStatic
    @JvmOverloads
    fun resolve(context: Context, file: File = defaultFile(context), override: String? = null): String =
        resolve(file, override)

    /** Variant without a [Context], for tests and tools. */
    @JvmStatic
    fun resolve(file: File, override: String? = null): String {
        if (override != null && isValid(override)) {
            if (stored(file) != override) write(override, file)
            return override
        }
        stored(file)?.let { return it }
        val id = UUID.randomUUID().toString().lowercase()
        write(id, file)
        return id
    }

    /** Forgets the id (analytics switched off, user asks for a reset). */
    @JvmStatic
    fun reset(file: File) {
        file.delete()
    }

    @JvmStatic
    fun reset(context: Context) = reset(defaultFile(context))

    internal fun stored(file: File): String? {
        val text = try {
            file.readText().trim()
        } catch (_: Exception) {
            return null
        }
        return text.takeIf { isValid(it) }
    }

    private fun write(id: String, file: File) {
        try {
            file.parentFile?.mkdirs()
            val temporary = File(file.parentFile, file.name + ".tmp")
            temporary.writeText(id)
            if (!temporary.renameTo(file)) {
                file.writeText(id)
                temporary.delete()
            }
        } catch (_: Exception) {
            // The id then lives for this run only.
        }
    }
}
