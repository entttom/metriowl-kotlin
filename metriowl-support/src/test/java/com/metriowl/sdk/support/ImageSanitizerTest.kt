package com.metriowl.sdk.support

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ImageSanitizerTest {
    /** A JPEG with EXIF: GPS, camera make and model, a comment, and the orientation. */
    private fun jpegWithMetadata(width: Int = 64, height: Int = 48, orientation: Int = ExifInterface.ORIENTATION_NORMAL, color: Int = Color.WHITE): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        val file = Files.createTempFile("metriowl", ".jpg").toFile()
        file.writeBytes(out.toByteArray())
        val exif = ExifInterface(file)
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, "48/1,12/1,29/1")
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, "N")
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, "16/1,22/1,25/1")
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, "E")
        exif.setAttribute(ExifInterface.TAG_MAKE, "Acme")
        exif.setAttribute(ExifInterface.TAG_MODEL, "Phone 1")
        exif.setAttribute(ExifInterface.TAG_USER_COMMENT, "secret place")
        exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, "2026:12:09 10:00:00")
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
        exif.saveAttributes()
        return file.readBytes().also { file.delete() }
    }

    private fun decode(data: ByteArray): Bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)!!

    @Test
    fun removesExifGpsAndCameraData() {
        val source = jpegWithMetadata()
        assertTrue("the test picture has the comment", String(source, Charsets.ISO_8859_1).contains("secret place"))
        assertNotNull(ExifInterface(ByteArrayInputStream(source)).getAttribute(ExifInterface.TAG_GPS_LATITUDE))

        val clean = ImageSanitizer.sanitize(source)
        assertEquals("image/jpeg", clean.contentType)
        val text = String(clean.data, Charsets.ISO_8859_1)
        for (needle in listOf("secret place", "Acme", "Phone 1", "2026:12:09", "Exif")) assertFalse("must not contain $needle", text.contains(needle))
        val exif = ExifInterface(ByteArrayInputStream(clean.data))
        assertNull(exif.getAttribute(ExifInterface.TAG_GPS_LATITUDE))
        assertNull(exif.getAttribute(ExifInterface.TAG_MAKE))
        assertNull(exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
        assertEquals(64, clean.width)
        assertEquals(48, clean.height)
    }

    @Test
    fun blackRectangleIsBurntIntoThePixels() {
        val clean = ImageSanitizer.sanitize(jpegWithMetadata(100, 100), listOf(NormalizedRect(0.1f, 0.1f, 0.5f, 0.5f)))
        val bitmap = decode(clean.data)
        val inside = bitmap.getPixel(30, 30)
        val outside = bitmap.getPixel(80, 80)
        assertTrue("covered pixel is dark", Color.red(inside) < 40 && Color.green(inside) < 40 && Color.blue(inside) < 40)
        assertTrue("other pixel is light", Color.red(outside) > 200)
    }

    @Test
    fun largePicturesAreScaledDownAndNeverUpscaled() {
        val big = ImageSanitizer.sanitize(jpegWithMetadata(3000, 1500))
        assertEquals(2048, big.width)
        assertEquals(1024, big.height)
        val small = ImageSanitizer.sanitize(jpegWithMetadata(300, 200))
        assertEquals(300, small.width)
        assertEquals(200, small.height)
    }

    @Test
    fun orientationIsAppliedAndNotKept() {
        // 90 degrees: a 64 x 48 picture becomes 48 x 64.
        val rotated = ImageSanitizer.sanitize(jpegWithMetadata(64, 48, ExifInterface.ORIENTATION_ROTATE_90))
        assertEquals(48, rotated.width)
        assertEquals(64, rotated.height)
        assertEquals(ExifInterface.ORIENTATION_UNDEFINED, ExifInterface(ByteArrayInputStream(rotated.data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED))
    }

    @Test
    fun pngStaysPng() {
        val bitmap = Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.TRANSPARENT)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        val clean = ImageSanitizer.sanitize(out.toByteArray())
        assertEquals("image/png", clean.contentType)
        assertEquals("png", clean.filenameExtension)
        assertEquals(0x89, clean.data[0].toInt() and 0xFF)
        // Transparency is flattened onto white.
        assertEquals(Color.WHITE, decode(clean.data).getPixel(5, 5))
    }

    @Test
    fun garbageIsRejected() {
        try {
            ImageSanitizer.sanitize(byteArrayOf(1, 2, 3, 4))
            fail()
        } catch (_: SupportError.InvalidImage) {
        }
        try {
            ImageSanitizer.sanitize(ByteArray(0))
            fail()
        } catch (_: SupportError.InvalidImage) {
        }
    }

    @Test
    fun redactionsOutsideThePictureAreIgnored() {
        val clean = ImageSanitizer.sanitize(jpegWithMetadata(50, 50), listOf(NormalizedRect(1.2f, 1.2f, 1.5f, 1.5f), NormalizedRect(0.5f, 0.5f, 0.5f, 0.9f)))
        assertTrue(Color.red(decode(clean.data).getPixel(25, 25)) > 200)
    }

    @Test
    fun pixelRectRoundsOutwardsAndClamps() {
        assertEquals(PixelRect(10, 10, 51, 51), ImageSanitizer.pixelRect(NormalizedRect(0.1f, 0.1f, 0.5f, 0.5f), 100, 100))
        assertEquals(PixelRect(0, 0, 100, 100), ImageSanitizer.pixelRect(NormalizedRect(-1f, -1f, 2f, 2f), 100, 100))
        assertNull(ImageSanitizer.pixelRect(NormalizedRect(0.5f, 0.5f, 0.5f, 0.6f), 100, 100))
        assertNull(ImageSanitizer.pixelRect(NormalizedRect(1.1f, 1.1f, 1.4f, 1.4f), 100, 100))
    }

    // MARK: through the queue

    @Test
    fun pictureIsReencodedWithoutMetadataBeforeItIsQueuedAndUploaded() = kotlinx.coroutines.test.runTest {
        var offline = true
        val transport = scripted { _, _ -> if (offline) FakeTransport.offline() else FakeTransport.fixture("06_conversation_create_with_image") }
        val t = makeCenter(transport)
        val source = jpegWithMetadata(120, 80)
        val result = t.center.createConversation(
            NewConversationDraft(ConversationCategory.Problem, "See the screenshot.", "Wrong layout", listOf(DraftImage(source, listOf(NormalizedRect(0f, 0f, 0.5f, 0.5f)))), diagnosticsConsent = false)
        )
        assertTrue(result is ConversationSubmission.Queued)
        // The queued file is already clean.
        val queued = File(t.directory, "outbox").listFiles()!!.single()
        val queuedText = String(queued.readBytes(), Charsets.ISO_8859_1)
        assertFalse(queuedText.contains("secret place"))
        assertFalse(queuedText.contains("Acme"))

        offline = false
        t.center.networkChanged(satisfied = true)
        val request = transport.requests("/conversations").last()
        assertTrue(request.header("Content-Type")!!.startsWith("multipart/form-data; boundary="))
        val body = String(request.body!!, Charsets.ISO_8859_1)
        assertTrue(body.contains("name=\"images[]\"; filename=\"image-1.jpg\""))
        assertFalse(body.contains("secret place"))
        assertFalse(body.contains("Acme"))
        assertEquals(0, File(t.directory, "outbox").listFiles()!!.size)
    }
}
