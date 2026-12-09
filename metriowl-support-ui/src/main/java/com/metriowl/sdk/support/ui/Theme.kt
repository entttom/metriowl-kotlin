package com.metriowl.sdk.support.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** How the SDK screens choose between light and dark. */
enum class MetriOwlAppearance {
    /** Follows the system setting. */
    Automatic,
    Light,
    Dark;

    /** Whether the dark scheme applies when the system is [systemDark]. */
    fun isDark(systemDark: Boolean): Boolean = when (this) {
        Automatic -> systemDark
        Light -> false
        Dark -> true
    }
}

/**
 * Settings of the SDK screens that the app can change at run time.
 *
 * [appearance] is the app's own override (for example from its settings screen): set it to [MetriOwlAppearance.Light],
 * [MetriOwlAppearance.Dark] or back to [MetriOwlAppearance.Automatic]. A value passed straight to
 * [MetriOwlMessenger] or [MetriOwlTheme] wins over it.
 */
object MetriOwlUi {
    var appearance: MetriOwlAppearance by mutableStateOf(MetriOwlAppearance.Automatic)
}

private val lightScheme = lightColorScheme(
    primary = Color(0xFF4F46C8), onPrimary = Color.White, primaryContainer = Color(0xFFE3E0FF), onPrimaryContainer = Color(0xFF14104F),
    secondaryContainer = Color(0xFFE6E4F4), onSecondaryContainer = Color(0xFF1B1A2C),
    background = Color(0xFFFBFAFF), surface = Color(0xFFFBFAFF), surfaceVariant = Color(0xFFE6E3F0), onSurfaceVariant = Color(0xFF47454F),
    surfaceContainer = Color(0xFFF1EFF8), surfaceContainerHigh = Color(0xFFEBE9F3), error = Color(0xFFBA1A1A)
)

private val darkScheme = darkColorScheme(
    primary = Color(0xFFC3BFFF), onPrimary = Color(0xFF2A2392), primaryContainer = Color(0xFF3F39A9), onPrimaryContainer = Color(0xFFE3E0FF),
    secondaryContainer = Color(0xFF424059), onSecondaryContainer = Color(0xFFE6E4F4),
    background = Color(0xFF131218), surface = Color(0xFF131218), surfaceVariant = Color(0xFF47454F), onSurfaceVariant = Color(0xFFC9C5D2),
    surfaceContainer = Color(0xFF1F1E25), surfaceContainerHigh = Color(0xFF2A2930), error = Color(0xFFFFB4AB)
)

/** The look of all SDK screens. [appearance] `null` uses [MetriOwlUi.appearance]. */
@Composable
fun MetriOwlTheme(appearance: MetriOwlAppearance? = null, content: @Composable () -> Unit) {
    val dark = (appearance ?: MetriOwlUi.appearance).isDark(isSystemInDarkTheme())
    MaterialTheme(colorScheme = if (dark) darkScheme else lightScheme, content = content)
}
