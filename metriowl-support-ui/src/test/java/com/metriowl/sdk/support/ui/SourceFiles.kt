package com.metriowl.sdk.support.ui

import java.io.File

/** Finds files of this module whether the tests run from the module folder or from the repository root. */
internal object SourceFiles {
    fun file(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, path).takeIf { it.exists() }?.let { return it }
            File(dir, "metriowl-support-ui/$path").takeIf { it.exists() }?.let { return it }
            dir = dir.parentFile
        }
        throw IllegalStateException("$path not found")
    }

    fun uiSources(): List<File> = file("src/main/java/com/metriowl/sdk/support/ui").listFiles { f -> f.extension == "kt" }!!.sortedBy { it.name }
}
