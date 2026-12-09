package com.metriowl.sdk.support.ui

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext

/**
 * How the chat window opens. With animations switched off (system setting "Remove animations" or an animator duration
 * scale of 0) the window only fades in and out: no scaling, no spring.
 */
object MessengerMotion {
    const val CROSS_FADE_MILLIS = 180

    enum class Kind { SpringScale, CrossFade }

    /** The system turns animations off by setting the animator duration scale to 0. */
    fun isReduced(animatorDurationScale: Float): Boolean = animatorDurationScale == 0f

    fun kind(reduceMotion: Boolean): Kind = if (reduceMotion) Kind.CrossFade else Kind.SpringScale

    fun isCrossFade(reduceMotion: Boolean): Boolean = kind(reduceMotion) == Kind.CrossFade

    fun chatEnter(reduceMotion: Boolean): EnterTransition =
        if (reduceMotion) fadeIn(tween(CROSS_FADE_MILLIS))
        else scaleIn(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow), initialScale = 0.15f, transformOrigin = TransformOrigin(1f, 1f)) +
            fadeIn(tween(200))

    fun chatExit(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) fadeOut(tween(CROSS_FADE_MILLIS))
        else scaleOut(tween(220), targetScale = 0.15f, transformOrigin = TransformOrigin(1f, 1f)) + fadeOut(tween(180))

    fun bubbleEnter(reduceMotion: Boolean): EnterTransition =
        if (reduceMotion) fadeIn(tween(CROSS_FADE_MILLIS)) else scaleIn(spring(dampingRatio = 0.6f), initialScale = 0.6f, transformOrigin = TransformOrigin(1f, 1f)) + fadeIn()

    fun bubbleExit(reduceMotion: Boolean): ExitTransition =
        if (reduceMotion) fadeOut(tween(CROSS_FADE_MILLIS)) else scaleOut(tween(180), targetScale = 0.8f, transformOrigin = TransformOrigin(1f, 1f)) + fadeOut(tween(150))

    internal fun currentScale(context: Context): Float =
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
}

/** Whether animations are off in the system settings; follows changes while the screen is shown. */
@Composable
internal fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    var reduced by remember { mutableStateOf(MessengerMotion.isReduced(MessengerMotion.currentScale(context))) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = MessengerMotion.isReduced(MessengerMotion.currentScale(context))
            }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return reduced
}
