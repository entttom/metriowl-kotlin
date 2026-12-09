package com.metriowl.sdk

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The id of an app that moves from the Aptabase SDK wrapper (`noBackupFilesDir/analytics-installation-id`, see the
 * integration guide) must stay the same: the usage analytics keeps counting the same installation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InstallationIdentityTest {
    private val wrapperId = "6f1d1a46-0c0b-4f55-9f43-3d8b2a7c2a11"

    @Test
    fun keepsTheIdWrittenByTheAptabaseWrapperInTheDefaultLocation() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        // Exactly what the wrapper of the old integration guide does.
        File(context.noBackupFilesDir, "analytics-installation-id").writeText(wrapperId)
        assertEquals(wrapperId, InstallationIdentity.resolve(context))
        assertEquals(wrapperId, InstallationIdentity.resolve(context))
    }

    @Test
    fun defaultFileIsInTheFolderAndroidDoesNotBackUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = InstallationIdentity.defaultFile(context)
        assertEquals("analytics-installation-id", file.name)
        assertEquals(context.noBackupFilesDir, file.parentFile)
        assertEquals("analytics-installation-id", InstallationIdentity.FILE_NAME)
    }

    @Test
    fun trimsWhitespaceAroundTheStoredId() {
        val file = File(tempDir(), "id")
        file.writeText("  $wrapperId\n")
        assertEquals(wrapperId, InstallationIdentity.resolve(file))
    }

    @Test
    fun createsAndPersistsALowercaseUuid() {
        val file = File(tempDir(), "sub/id")
        val id = InstallationIdentity.resolve(file)
        assertTrue(InstallationIdentity.isValid(id))
        assertEquals(id, id.lowercase())
        assertEquals(36, id.length)
        assertEquals(id, file.readText())
        assertEquals(id, InstallationIdentity.resolve(file))
    }

    @Test
    fun invalidStoredIdIsReplaced() {
        val file = File(tempDir(), "id")
        file.writeText("short")
        val id = InstallationIdentity.resolve(file)
        assertNotEquals("short", id)
        assertTrue(InstallationIdentity.isValid(id))
    }

    @Test
    fun explicitIdWinsAndIsStored() {
        val file = File(tempDir(), "id")
        file.writeText(wrapperId)
        assertEquals("my-own-id-12345", InstallationIdentity.resolve(file, override = "my-own-id-12345"))
        assertEquals("my-own-id-12345", file.readText())
    }

    @Test
    fun invalidExplicitIdIsIgnored() {
        val file = File(tempDir(), "id")
        file.writeText(wrapperId)
        assertEquals(wrapperId, InstallationIdentity.resolve(file, override = "bad id!"))
    }

    @Test
    fun validation() {
        assertTrue(InstallationIdentity.isValid("abcdefgh"))
        assertTrue(InstallationIdentity.isValid("A_b-9".padEnd(64, 'x')))
        assertFalse(InstallationIdentity.isValid("short"))
        assertFalse(InstallationIdentity.isValid("x".repeat(65)))
        assertFalse(InstallationIdentity.isValid("has space 12345"))
        assertFalse(InstallationIdentity.isValid("umlaut-ä-123456"))
    }

    @Test
    fun resetForgetsTheId() {
        val file = File(tempDir(), "id")
        val id = InstallationIdentity.resolve(file)
        InstallationIdentity.reset(file)
        assertFalse(file.exists())
        assertNotEquals(id, InstallationIdentity.resolve(file))
    }

    @Test
    fun initOptionsIgnoreAnInvalidInstallationIdAndBlankAppVersion() {
        assertNull(InitOptions(installationId = "bad").installationId)
        assertEquals("valid-id-1234", InitOptions(installationId = "valid-id-1234").installationId)
        assertNull(InitOptions(appVersion = "   ").appVersion)
        assertEquals("2.0.0", InitOptions(appVersion = "2.0.0").appVersion)
        assertNull(InitOptions(flushIntervalMillis = 0).flushIntervalMillis)
    }
}
