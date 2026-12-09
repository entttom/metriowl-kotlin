package com.metriowl.sdk.support

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A rectangle in normalized coordinates (0..1) of the upright picture, origin at the top left. */
data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** A pixel rectangle. */
internal data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

/** A picture after the SDK has re-encoded it. */
class SanitizedImage(val data: ByteArray, val contentType: String, val width: Int, val height: Int) {
    val filenameExtension: String get() = if (contentType == "image/png") "png" else "jpg"
}

/**
 * Re-encodes pictures before the upload: no EXIF (GPS, device, time), no XMP, no comments, no embedded thumbnails,
 * rotated upright, longest edge at most 2048 pixels, and black rectangles burnt in where the user covered something.
 *
 * The server cleans pictures too, but only the SDK can make sure that a blacked-out area is really gone: the covered
 * pixels are replaced before the picture leaves the device.
 */
object ImageSanitizer {
    const val MAX_EDGE = 2048

    /** The server accepts 8 MB per picture; stay well below. */
    internal const val MAX_BYTES = 7_000_000

    /**
     * @param data JPEG, PNG, WebP, HEIC or anything else `BitmapFactory` reads.
     * @param redactions Rectangles to black out in normalized coordinates of the upright picture.
     * @throws SupportError.InvalidImage when the picture cannot be read.
     */
    @JvmStatic
    @JvmOverloads
    fun sanitize(data: ByteArray, redactions: List<NormalizedRect> = emptyList(), maxEdge: Int = MAX_EDGE): SanitizedImage {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        val sourceWidth = bounds.outWidth
        val sourceHeight = bounds.outHeight
        if (sourceWidth <= 0 || sourceHeight <= 0) throw SupportError.InvalidImage()
        val wantsPng = bounds.outMimeType == "image/png"

        // Decode at a size close to the target to keep memory low.
        var sample = 1
        while (max(sourceWidth, sourceHeight) / (sample * 2) >= maxEdge) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw SupportError.InvalidImage()

        val orientation = try {
            ExifInterface(ByteArrayInputStream(data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val rotated = uprightMatrix(orientation)
        // Rotating around the origin moves the picture out of the canvas: shift it back.
        val box = RectF(0f, 0f, decoded.width.toFloat(), decoded.height.toFloat())
        rotated.mapRect(box)
        rotated.postTranslate(-box.left, -box.top)
        val uprightWidth = box.width().toInt()
        val uprightHeight = box.height().toInt()
        val scale = min(1f, maxEdge.toFloat() / max(uprightWidth, uprightHeight))
        rotated.postScale(scale, scale)
        val width = max(1, (uprightWidth * scale).toInt())
        val height = max(1, (uprightHeight * scale).toInt())

        val flat = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(flat)
        // Opaque background first: transparent pixels would turn black in a JPEG.
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(decoded, rotated, Paint(Paint.FILTER_BITMAP_FLAG))
        decoded.recycle()

        val black = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
        for (redaction in redactions) {
            val rect = pixelRect(redaction, width, height) ?: continue
            canvas.drawRect(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat(), black)
        }

        if (wantsPng) {
            val png = encode(flat, Bitmap.CompressFormat.PNG, 100)
            if (png.size <= MAX_BYTES) return SanitizedImage(png, "image/png", width, height)
        }
        var quality = 85
        while (true) {
            // Bitmap.compress writes only pixels: no source properties, so nothing else reaches the file.
            val jpeg = encode(flat, Bitmap.CompressFormat.JPEG, quality)
            if (jpeg.size <= MAX_BYTES || quality <= 40) return SanitizedImage(jpeg, "image/jpeg", width, height)
            quality -= 15
        }
    }

    /**
     * Decodes [data] for display: rotated upright (EXIF orientation applied) and scaled down to at most [maxEdge] pixels.
     * Returns null when the picture cannot be read. The editor for covering areas shows exactly this picture, so the
     * normalized rectangles it returns match [sanitize].
     */
    @JvmStatic
    @JvmOverloads
    fun decodeUpright(data: ByteArray, maxEdge: Int = MAX_EDGE): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val matrix = uprightMatrix(orientationOf(data))
        val box = RectF(0f, 0f, decoded.width.toFloat(), decoded.height.toFloat())
        matrix.mapRect(box)
        if (matrix.isIdentity && max(decoded.width, decoded.height) <= maxEdge) return decoded
        matrix.postTranslate(-box.left, -box.top)
        val scale = min(1f, maxEdge.toFloat() / max(box.width(), box.height()))
        matrix.postScale(scale, scale)
        val result = Bitmap.createBitmap(max(1, (box.width() * scale).toInt()), max(1, (box.height() * scale).toInt()), Bitmap.Config.ARGB_8888)
        Canvas(result).apply {
            drawColor(Color.WHITE)
            drawBitmap(decoded, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        decoded.recycle()
        return result
    }

    private fun orientationOf(data: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(data)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    /**
     * The pixel rectangle that covers [rect] in a picture of [width] x [height] pixels, rounded outwards (a covered area
     * is never smaller than the one the user drew). Null for empty rectangles and those outside the picture.
     */
    internal fun pixelRect(rect: NormalizedRect, width: Int, height: Int): PixelRect? {
        val left = max(0f, rect.left)
        val top = max(0f, rect.top)
        val right = min(1f, rect.right)
        val bottom = min(1f, rect.bottom)
        if (right <= left || bottom <= top) return null
        return PixelRect(
            left = floor(left * width).toInt().coerceIn(0, width),
            top = floor(top * height).toInt().coerceIn(0, height),
            right = (ceil(right * width).toInt() + 1).coerceIn(0, width),
            bottom = (ceil(bottom * height).toInt() + 1).coerceIn(0, height)
        )
    }

    /** The matrix that turns a picture with the EXIF [orientation] upright. */
    internal fun uprightMatrix(orientation: Int): Matrix {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(-90f)
        }
        return matrix
    }

    private fun encode(bitmap: Bitmap, format: Bitmap.CompressFormat, quality: Int): ByteArray {
        val output = ByteArrayOutputStream()
        if (!bitmap.compress(format, quality, output)) throw SupportError.InvalidImage()
        return output.toByteArray()
    }
}
