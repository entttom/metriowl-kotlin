package com.metriowl.sdk.support.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.metriowl.sdk.support.MetriOwlPush
import com.metriowl.sdk.support.SupportCenter
import kotlinx.coroutines.launch

/** The state of the notification permission. */
enum class PushStatus {
    /** Not read yet. */
    Unknown,

    /** The system has not asked yet: the explanation may be shown. */
    NotDetermined,

    /** The user said no (or switched notifications off in the system settings). */
    Denied,
    Authorized
}

/**
 * The state of the notification permission (Android 13 and higher: `POST_NOTIFICATIONS`).
 *
 * Apple's rule for a screen shown before a system permission prompt (App Review 5.1.1(iv)) is applied on Android too:
 * the explanation has one neutral button ("Continue"), it cannot be postponed or skipped, and continuing triggers the
 * system dialog right away. After a denial the SDK explains and links to the notification settings of the app instead
 * of asking again.
 */
object PushPermissionModel {
    private const val PREFS = "metriowl_support_ui"
    private const val ASKED = "notification_permission_asked"

    var status: PushStatus by mutableStateOf(PushStatus.Unknown)
        private set

    /** Reads the current permission. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        status = when {
            Build.VERSION.SDK_INT < 33 -> if (NotificationManagerCompat.from(app).areNotificationsEnabled()) PushStatus.Authorized else PushStatus.Denied
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ->
                if (NotificationManagerCompat.from(app).areNotificationsEnabled()) PushStatus.Authorized else PushStatus.Denied
            wasAsked(app) -> PushStatus.Denied
            else -> PushStatus.NotDetermined
        }
    }

    private fun wasAsked(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ASKED, false)

    /** The answer of the system dialog. Only the Continue button of the pre-prompt leads here. */
    internal fun permissionResult(context: Context, granted: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ASKED, true).apply()
        status = if (granted) PushStatus.Authorized else PushStatus.Denied
        if (granted) MetriOwlPush.onPermissionGranted?.invoke()
    }

    /** Opens the notification settings of this app. */
    fun openSystemSettings(context: Context) {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Exception) {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    internal fun preferences(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/**
 * Presents the explanation before the system dialog for notifications, full screen and without a way to skip it.
 *
 * The screen looks at the permission first: only while the system has not asked yet does it show the explanation (its
 * Continue button opens the system dialog). After a denial it explains and links to the notification settings instead of
 * asking again; when notifications are already on, it closes by itself.
 */
@Composable
fun MetriOwlPushPrompt(visible: Boolean, onFinished: () -> Unit, appearance: MetriOwlAppearance? = null) {
    if (!visible) return
    val context = LocalContext.current
    LaunchedEffect(Unit) { PushPermissionModel.refresh(context) }
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false, usePlatformDefaultWidth = false)
    ) {
        MetriOwlTheme(appearance) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                when (PushPermissionModel.status) {
                    PushStatus.NotDetermined -> PushPromptContent(onFinished)
                    PushStatus.Denied -> PushDeniedContent(onFinished)
                    PushStatus.Authorized -> LaunchedEffect(Unit) { onFinished() }
                    PushStatus.Unknown -> Unit
                }
            }
        }
    }
}

// BEGIN PushPrompt (checked by PushPromptSourceTest: one neutral button, no way to skip)
/** The explanation before the system dialog. One neutral button, no way to skip or postpone. */
@Composable
internal fun PushPromptContent(onFinished: () -> Unit) {
    val context = LocalContext.current
    var working by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        PushPermissionModel.permissionResult(context, granted)
        working = false
        onFinished()
    }
    BackHandler(enabled = true) { }
    PromptLayout(
        icon = { Icon(Icons.Filled.Notifications, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary) },
        title = stringResource(R.string.metriowl_replies_notifications),
        text = stringResource(R.string.metriowl_push_explain)
    ) {
        Button(
            onClick = {
                working = true
                if (Build.VERSION.SDK_INT >= 33) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                else { PushPermissionModel.permissionResult(context, true); working = false; onFinished() }
            },
            enabled = !working,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.metriowl_continue_action)) }
    }
}
// END PushPrompt

/** Shown instead of the explanation when the permission was already denied: nothing to ask, so a way to the settings and a way out. */
@Composable
internal fun PushDeniedContent(onFinished: () -> Unit) {
    val context = LocalContext.current
    PromptLayout(
        icon = { Icon(Icons.Filled.NotificationsOff, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        title = stringResource(R.string.metriowl_notifications_off),
        text = stringResource(R.string.metriowl_notifications_denied_hint)
    ) {
        Button(onClick = { PushPermissionModel.openSystemSettings(context) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.metriowl_open_settings))
        }
        TextButton(onClick = onFinished) { Text(stringResource(R.string.metriowl_close)) }
    }
}

@Composable
private fun PromptLayout(icon: @Composable () -> Unit, title: String, text: String, buttons: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(Modifier.widthIn(max = 480.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            icon()
            Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.size(8.dp))
            buttons()
        }
    }
}

/** The notification row of the support list: set up, explain after a denial with a link to the settings, or switch the news push. */
@Composable
internal fun PushSettingsSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showPrompt by remember { mutableStateOf(false) }
    // Off until the user switches it on: the server sends announcement pushes only after this opt-in.
    var announcementPush by remember { mutableStateOf(PushPermissionModel.preferences(context).getBoolean("announcement_push", false)) }
    LaunchedEffect(showPrompt) { PushPermissionModel.refresh(context) }
    when (PushPermissionModel.status) {
        PushStatus.Unknown -> Unit
        PushStatus.NotDetermined -> TextButton(onClick = { showPrompt = true }, Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Notifications, null, Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.metriowl_get_notifications), Modifier.weight(1f))
        }
        PushStatus.Denied -> Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.NotificationsOff, null, Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.metriowl_notifications_off), style = MaterialTheme.typography.titleSmall)
            }
            Text(stringResource(R.string.metriowl_notifications_denied_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { PushPermissionModel.openSystemSettings(context) }) { Text(stringResource(R.string.metriowl_open_settings)) }
        }
        PushStatus.Authorized -> Row(
            Modifier.fillMaxWidth().toggleable(value = announcementPush, role = Role.Switch, onValueChange = { enabled ->
                announcementPush = enabled
                PushPermissionModel.preferences(context).edit().putBoolean("announcement_push", enabled).apply()
                scope.launch { runCatching { SupportCenter.shared.setAnnouncementPush(enabled) } }
            }).padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Filled.Campaign, null, Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text(stringResource(R.string.metriowl_also_news), Modifier.weight(1f))
            Switch(checked = announcementPush, onCheckedChange = null)
        }
    }
    MetriOwlPushPrompt(visible = showPrompt, onFinished = { showPrompt = false })
}
