package com.metriowl.sdk.support

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Everything the SDK keeps lives in the folder Android never backs up, and the library ships rules as a second line of defence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StorageLocationTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun supportStorageIsInNoBackupFilesDir() {
        val directory = SupportStorage.defaultDirectory(context)
        assertTrue(directory.path.startsWith(context.noBackupFilesDir.path))
        SupportStorage(directory)
        assertTrue(File(directory, "outbox").isDirectory)
    }

    @Test
    fun backupRulesExcludeTheSdkFiles() {
        for (name in listOf("metriowl_backup_rules.xml", "metriowl_data_extraction_rules.xml")) {
            val text = sourceFile("src/main/res/xml/$name").readText()
            assertTrue("$name excludes the SDK folder", text.contains("""<exclude domain="file" path="MetriOwl" />"""))
            assertTrue("$name excludes the installation id", text.contains("analytics-installation-id"))
        }
        val extraction = sourceFile("src/main/res/xml/metriowl_data_extraction_rules.xml").readText()
        assertTrue(extraction.contains("<cloud-backup>") && extraction.contains("<device-transfer>"))
    }

    @Test
    fun theSecretIsEncryptedWithAKeystoreKeyAndKeptOutOfBackups() {
        val source = sourceFile("src/main/java/com/metriowl/sdk/support/SecretStore.kt").readText()
        assertTrue(source.contains("AndroidKeyStore"))
        assertTrue(source.contains("noBackupFilesDir"))
        assertEquals(false, source.contains("SharedPreferences"))
        assertEquals(false, source.contains("Log."))
    }

    private fun sourceFile(path: String): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val candidate = File(dir, path)
            if (candidate.exists()) return candidate
            val inModule = File(dir, "metriowl-support/$path")
            if (inModule.exists()) return inModule
            dir = dir.parentFile
        }
        throw IllegalStateException("$path not found")
    }
}
