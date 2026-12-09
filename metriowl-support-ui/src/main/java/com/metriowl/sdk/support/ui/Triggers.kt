package com.metriowl.sdk.support.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.sqrt

internal fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}

/**
 * Recognizes a shake from accelerometer samples: [shakesNeeded] strong movements within [windowMillis], then a pause of
 * [cooldownMillis] before the next shake counts. No Android classes, so it is easy to test.
 */
class ShakeCounter(
    private val thresholdG: Float = 2.6f,
    private val windowMillis: Long = 900,
    private val shakesNeeded: Int = 3,
    private val cooldownMillis: Long = 2500
) {
    private var count = 0
    private var windowStart = 0L
    private var lastStrong = -1_000_000L
    private var cooldownUntil = -1_000_000L

    /** Feeds one sample (m/s², including gravity). Returns true when a shake was completed. */
    fun onSample(x: Float, y: Float, z: Float, timeMillis: Long): Boolean {
        if (timeMillis < cooldownUntil) return false
        val g = sqrt(x * x + y * y + z * z) / 9.80665f
        if (g < thresholdG) return false
        // One physical movement produces several samples: count it once.
        if (timeMillis - lastStrong < 120) { lastStrong = timeMillis; return false }
        lastStrong = timeMillis
        if (count == 0 || timeMillis - windowStart > windowMillis) {
            count = 0
            windowStart = timeMillis
        }
        count++
        if (count >= shakesNeeded) {
            count = 0
            cooldownUntil = timeMillis + cooldownMillis
            return true
        }
        return false
    }
}

/** Listens to the accelerometer while it is registered. */
internal class ShakeDetector(private val context: Context, private val onShake: () -> Unit) : SensorEventListener {
    private val counter = ShakeCounter()
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    fun start() {
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        manager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (counter.onSample(event.values[0], event.values[1], event.values[2], event.timestamp / 1_000_000)) onShake()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/** Android 14 and higher tell the app when the user took a screenshot (permission DETECT_SCREEN_CAPTURE). */
internal class ScreenshotWatcher(private val activity: Activity, private val onScreenshot: () -> Unit) {
    private var callback: Activity.ScreenCaptureCallback? = null

    fun start() {
        if (Build.VERSION.SDK_INT < 34 || callback != null) return
        val cb = Activity.ScreenCaptureCallback { onScreenshot() }
        try {
            activity.registerScreenCaptureCallback(activity.mainExecutor, cb)
            callback = cb
        } catch (_: SecurityException) {
            // The app removed the permission from its manifest: no detection.
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT < 34) return
        callback?.let { activity.unregisterScreenCaptureCallback(it) }
        callback = null
    }
}

/** A picture of the app's own window (what the user sees), as PNG. Null when the window cannot be copied. */
internal suspend fun captureWindow(activity: Activity): ByteArray? {
    val view = activity.window.decorView
    if (view.width <= 0 || view.height <= 0) return null
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    val ok = suspendCancellableCoroutine { continuation ->
        try {
            PixelCopy.request(activity.window, bitmap, { result -> continuation.resume(result == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
            continuation.resume(false)
        }
    }
    if (!ok) return null
    return withContext(Dispatchers.Default) { ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
}
