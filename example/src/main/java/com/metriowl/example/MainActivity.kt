package com.metriowl.example

import android.app.LocaleManager
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.metriowl.sdk.MetriOwl
import com.metriowl.sdk.support.MetriOwlPush
import com.metriowl.sdk.support.ConversationCategory
import com.metriowl.sdk.support.ui.MessengerOptions
import com.metriowl.sdk.support.ui.MetriOwlAppearance
import com.metriowl.sdk.support.ui.MetriOwlMessenger
import com.metriowl.sdk.support.ui.MetriOwlPushPrompt
import com.metriowl.sdk.support.ui.MetriOwlTheme
import com.metriowl.sdk.support.ui.MetriOwlUi
import com.metriowl.sdk.support.ui.PreparedReport
import com.metriowl.sdk.support.ui.SupportModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Launch extras for trying things out: `adb shell am start -n ... --es appearance dark --ez openSupport true`.
        intent.getStringExtra("appearance")?.let { value -> MetriOwlAppearance.entries.firstOrNull { it.name.equals(value, true) }?.let { MetriOwlUi.appearance = it } }
        setContent {
            // One appearance setting drives the app and the SDK screens.
            MetriOwlTheme {
                MetriOwlMessenger(MessengerOptions(shakeToReport = true, screenshotPrompt = true, crashFollowUp = true)) {
                    HomeScreen(openSupport = intent.getBooleanExtra("openSupport", false), openPush = intent.getBooleanExtra("openPush", false))
                }
            }
        }
        // A tap on a push notification of the team carries the conversation.
        MetriOwlPush.conversationIdFrom(intent)?.let { SupportModel.openChat(it) }
    }
}

@Composable
private fun HomeScreen(openSupport: Boolean, openPush: Boolean) {
    var showPush by remember { mutableStateOf(openPush) }
    val context = LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp).widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("MetriOwl Example", style = MaterialTheme.typography.headlineMedium)
            Text(stringResource(R.string.host_hint, BuildConfig.METRIOWL_HOST), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.appearance), style = MaterialTheme.typography.titleMedium)
            val labels = listOf(R.string.automatic, R.string.light, R.string.dark)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                MetriOwlAppearance.entries.forEachIndexed { index, value ->
                    SegmentedButton(
                        selected = MetriOwlUi.appearance == value, onClick = { MetriOwlUi.appearance = value },
                        shape = SegmentedButtonDefaults.itemShape(index, MetriOwlAppearance.entries.size)
                    ) { Text(stringResource(labels[index])) }
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (tag in listOf("en", "de")) OutlinedButton({ context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag) }) { Text(tag.uppercase()) }
                }
            }

            Text(stringResource(R.string.support), style = MaterialTheme.typography.titleMedium)
            Button({ SupportModel.openChat() }) { Text(stringResource(R.string.help_feedback)) }
            OutlinedButton({ showPush = true }) { Text(stringResource(R.string.notifications)) }
            OutlinedButton({ MetriOwlPush.onNewToken("example-fcm-token-0123456789:APA91bExampleTokenForTheMockServer", announcements = true) }) { Text(stringResource(R.string.fake_token)) }

            Text(stringResource(R.string.triggers), style = MaterialTheme.typography.titleMedium)
            OutlinedButton({
                // The same thing that happens after the system reported a screenshot, without a picture.
                SupportModel.preparedReport = PreparedReport(ConversationCategory.Problem)
                SupportModel.openChat()
            }) { Text(stringResource(R.string.simulate_screenshot)) }
            OutlinedButton({ MetriOwl.instance.trackError(RuntimeException("Simulated crash"), fatal = true) }) { Text(stringResource(R.string.simulate_crash)) }
            Text(stringResource(R.string.shake_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.analytics), style = MaterialTheme.typography.titleMedium)
            OutlinedButton({ MetriOwl.instance.trackEvent("button_tapped", mapOf("screen" to "home")) }) { Text(stringResource(R.string.track_event)) }
        }
    }
    if (openSupport) androidx.compose.runtime.LaunchedEffect(Unit) { SupportModel.openChat() }
    MetriOwlPushPrompt(visible = showPush, onFinished = { showPush = false })
}
