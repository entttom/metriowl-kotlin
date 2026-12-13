package com.metriowl.sdk.support.ui

import android.content.Context
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * The user's own choice about shake-to-report on this device. It can only turn the offer off: a shake is offered when the
 * app switched it on ([MessengerOptions.shakeToReport]), the team allows it and the user has not turned it off.
 */
object MetriOwlShakeSetting {
    private const val KEY = "shake_to_report"

    // Kept as Compose state so that the messenger stops listening as soon as the switch changes.
    private var changed: Boolean? by mutableStateOf(null)

    /** Whether the user wants to be asked after a shake; on when nothing is stored. */
    fun isEnabled(context: Context): Boolean = changed ?: PushPermissionModel.preferences(context).getBoolean(KEY, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        PushPermissionModel.preferences(context).edit().putBoolean(KEY, enabled).apply()
        changed = enabled
    }
}

/**
 * The switch "Shake to report a problem". [SupportScreen] shows it by itself; put it into your own settings screen if you
 * want it there as well.
 */
@Composable
fun MetriOwlShakeToggle(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val enabled = MetriOwlShakeSetting.isEnabled(context)
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(value = enabled, role = Role.Switch, onValueChange = { MetriOwlShakeSetting.setEnabled(context, it) })
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Vibration, null, Modifier.size(20.dp))
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.metriowl_shake_toggle), Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = null)
    }
}
