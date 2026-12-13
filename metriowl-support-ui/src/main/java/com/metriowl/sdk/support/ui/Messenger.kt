package com.metriowl.sdk.support.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.metriowl.sdk.MetriOwl
import com.metriowl.sdk.support.Announcement
import com.metriowl.sdk.support.AnnouncementReceiptKind
import com.metriowl.sdk.support.ConversationCategory
import com.metriowl.sdk.support.StateRefreshReason
import com.metriowl.sdk.support.SupportCenter
import kotlinx.coroutines.launch

/**
 * Which parts of the messenger are on. The three triggers are off unless you switch them on, and the team can still
 * switch each of them off in the MetriOwl settings of the app. The user can turn off the shake offer in [SupportScreen]
 * (see [MetriOwlShakeSetting]).
 */
data class MessengerOptions(
    /** Show the speech bubble when the team has answered. */
    val showsBubble: Boolean = true,
    /** Show announcements once as a popup. */
    val showsAnnouncements: Boolean = true,
    /** Offer to report a problem after the device was shaken. */
    val shakeToReport: Boolean = false,
    /** Offer to report a problem after the user took a screenshot (Android 14 and higher). */
    val screenshotPrompt: Boolean = false,
    /** Offer to describe what happened after the app ended with a fatal error in its last run. */
    val crashFollowUp: Boolean = false
)

private enum class OfferKind { Shake, Screenshot, Crash }

private class ReportOffer(val kind: OfferKind, val screenshot: ByteArray? = null, val sessionId: String? = null)

/**
 * Adds the MetriOwl messenger to the app's main screen: a speech bubble for new replies of the team, the animated chat
 * window, announcements and, if switched on, the shake, screenshot and crash follow-up prompts.
 *
 * ```kotlin
 * MetriOwlMessenger(MessengerOptions(shakeToReport = true)) { MyApp() }
 * ```
 *
 * [appearance] `null` follows [MetriOwlUi.appearance] (by default the system setting).
 */
@Composable
fun MetriOwlMessenger(
    options: MessengerOptions = MessengerOptions(),
    appearance: MetriOwlAppearance? = null,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reduceMotion = rememberReduceMotion()
    var announcement by remember { mutableStateOf<Announcement?>(null) }
    var offer by remember { mutableStateOf<ReportOffer?>(null) }
    var bubbleDismissedAt by remember { mutableIntStateOf(0) }
    val model = SupportModel
    val settings = model.state?.settings

    suspend fun presentAnnouncementIfDue() {
        if (!options.showsAnnouncements || announcement != null || !MetriOwl.instance.isConfigured) return
        val due = SupportCenter.shared.announcementToPresent() ?: return
        announcement = due
        // "Shown" is reported and remembered locally right away; the receipt waits in the queue when offline.
        SupportCenter.shared.reportAnnouncement(due.id, AnnouncementReceiptKind.Shown)
    }

    fun offerReport(kind: OfferKind) {
        if (model.isChatOpen || offer != null) return
        scope.launch {
            val picture = context.findActivity()?.let { captureWindow(it) }
            offer = ReportOffer(kind, screenshot = picture)
        }
    }

    LaunchedEffect(options.shakeToReport) { model.shakeConfigured = options.shakeToReport }
    LaunchedEffect(Unit) {
        model.start()
        if (options.crashFollowUp && MetriOwl.instance.isConfigured) {
            MetriOwl.instance.installUncaughtExceptionMarker()
            val marker = MetriOwl.instance.takeFatalErrorMarker()
            if (marker != null) {
                model.refresh(StateRefreshReason.Launch)
                if (model.state?.settings?.crashPromptEnabled != false) offer = ReportOffer(OfferKind.Crash, sessionId = marker.sessionId.ifEmpty { null })
            }
        }
        presentAnnouncementIfDue()
    }
    LaunchedEffect(model.state) { presentAnnouncementIfDue() }
    LaunchedEffect(model.isChatOpen) { if (MetriOwl.instance.isConfigured) runCatching { SupportCenter.shared.setChatOpen(model.isChatOpen) } }
    DisposableEffect(Unit) {
        val listener: (Boolean) -> Unit = { foreground ->
            if (foreground) scope.launch { model.refresh(StateRefreshReason.Foreground); presentAnnouncementIfDue() }
        }
        MetriOwl.instance.addForegroundListener(listener)
        onDispose { MetriOwl.instance.removeForegroundListener(listener) }
    }
    val shakeOn = options.shakeToReport && settings?.shakeEnabled != false && MetriOwlShakeSetting.isEnabled(context)
    DisposableEffect(shakeOn) {
        val detector = if (shakeOn) ShakeDetector(context) { offerReport(OfferKind.Shake) } else null
        detector?.start()
        onDispose { detector?.stop() }
    }
    val screenshotOn = options.screenshotPrompt && settings?.screenshotEnabled != false
    DisposableEffect(screenshotOn) {
        val watcher = context.findActivity()?.takeIf { screenshotOn }?.let { ScreenshotWatcher(it) { offerReport(OfferKind.Screenshot) } }
        watcher?.start()
        onDispose { watcher?.stop() }
    }
    BackHandler(enabled = model.isChatOpen) { model.closeChat() }

    Box(modifier.fillMaxSize()) {
        content()
        MetriOwlTheme(appearance) {
            Overlays(options, reduceMotion, bubbleDismissedAt, onBubbleDismiss = { bubbleDismissedAt = model.unread }, onOpened = { bubbleDismissedAt = 0 })
            announcement?.takeIf { !model.isChatOpen }?.let { current ->
                AnnouncementPopup(current) { kind ->
                    announcement = null
                    scope.launch { SupportCenter.shared.reportAnnouncement(current.id, kind) }
                }
            }
            offer?.let { current ->
                val crash = current.kind == OfferKind.Crash
                AlertDialog(
                    onDismissRequest = { offer = null },
                    title = { Text(stringResource(if (crash) R.string.metriowl_crash_title else R.string.metriowl_report_problem_title)) },
                    text = { Text(stringResource(if (crash) R.string.metriowl_crash_message else R.string.metriowl_screenshot_attached)) },
                    confirmButton = {
                        TextButton({
                            model.preparedReport = PreparedReport(if (crash) ConversationCategory.Bug else ConversationCategory.Problem, current.screenshot, current.sessionId)
                            model.openChat()
                            offer = null
                        }) { Text(stringResource(R.string.metriowl_report_problem)) }
                    },
                    dismissButton = { TextButton({ offer = null }) { Text(stringResource(R.string.metriowl_not_now)) } }
                )
            }
        }
    }
}

@Composable
private fun Overlays(options: MessengerOptions, reduceMotion: Boolean, dismissedAt: Int, onBubbleDismiss: () -> Unit, onOpened: () -> Unit) {
    val model = SupportModel
    val state = model.state
    val latest = state?.conversations?.maxByOrNull { it.lastTeamMessageAt?.toEpochMilli() ?: 0L }
    val bubbleVisible = options.showsBubble && !model.isChatOpen && state != null && state.unread > 0 && state.unread != dismissedAt

    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        AnimatedVisibility(
            bubbleVisible, Modifier.align(Alignment.BottomEnd).padding(16.dp),
            enter = MessengerMotion.bubbleEnter(reduceMotion), exit = MessengerMotion.bubbleExit(reduceMotion)
        ) {
            SpeechBubble(
                title = stringResource(R.string.metriowl_new_reply), text = latest?.preview.orEmpty(), count = model.unread,
                onOpen = { model.openChat(latest?.id); onOpened() }, onDismiss = onBubbleDismiss
            )
        }
    }
    AnimatedVisibility(model.isChatOpen, enter = fadeIn(tween(MessengerMotion.CROSS_FADE_MILLIS)), exit = fadeOut(tween(MessengerMotion.CROSS_FADE_MILLIS))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { model.closeChat() }
)
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
        AnimatedVisibility(
            model.isChatOpen, Modifier.fillMaxSize(),
            enter = MessengerMotion.chatEnter(reduceMotion), exit = MessengerMotion.chatExit(reduceMotion)
        ) { ChatWindow(onClose = { model.closeChat() }) }
    }
}

/** The small card that announces a new reply, with a tail at the bottom right. */
@Composable
internal fun SpeechBubble(title: String, text: String, count: Int, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier.widthIn(max = 340.dp),
        shape = BUBBLE_SHAPE, shadowElevation = 6.dp, color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Row(Modifier.weight(1f, fill = false).clickable(onClick = onOpen).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp)) {
                    Icon(Icons.Filled.ChatBubble, null, Modifier.size(32.dp).align(Alignment.CenterStart), tint = MaterialTheme.colorScheme.primary)
                    Box(Modifier.align(Alignment.TopEnd).clip(CircleShape).background(MaterialTheme.colorScheme.error).padding(horizontal = 6.dp, vertical = 1.dp)) {
                        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onError)
                    }
                }
                Column(Modifier.padding(start = 12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
            }
            IconButton(onDismiss, Modifier.size(40.dp)) { Icon(Icons.Filled.Close, stringResource(R.string.metriowl_hide), Modifier.size(16.dp)) }
        }
    }
}

private val BUBBLE_SHAPE = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 4.dp)

/**
 * The chat window: a sheet nearly as high as the screen on phones, a card in the bottom right corner on tablets.
 */
@Composable
internal fun ChatWindow(onClose: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < ListDetailBreakpoint
        val shape = RoundedCornerShape(if (compact) 22.dp else 18.dp)
        Surface(
            Modifier
                .align(if (compact) Alignment.BottomCenter else Alignment.BottomEnd)
                .padding(if (compact) 8.dp else 24.dp)
                .then(if (compact) Modifier.fillMaxWidth().height(maxHeight * 0.92f) else Modifier.width(minOf(maxWidth - 32.dp, 880.dp)).height(minOf(maxHeight - 48.dp, 720.dp)))
                .shadow(24.dp, shape).clip(shape),
            shape = shape, color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) { SupportScreen(onClose = onClose) }
    }
}

/** An announcement of the team, shown once. */
@Composable
internal fun AnnouncementPopup(announcement: Announcement, onFinish: (AnnouncementReceiptKind) -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = { onFinish(AnnouncementReceiptKind.Dismissed) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(24.dp).widthIn(max = 420.dp), shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
            Column {
                announcement.imagePath?.let { ServerImage(it, Modifier.fillMaxWidth(), height = 150.dp, contentScale = ContentScale.Crop) }
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(announcement.title, style = MaterialTheme.typography.titleLarge)
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) { Text(markdownText(announcement.body), style = MaterialTheme.typography.bodyMedium) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ onFinish(AnnouncementReceiptKind.Dismissed) }) { Text(stringResource(R.string.metriowl_close)) }
                        announcement.cta?.takeIf { InlineMarkdown.isSafeUrl(it.url) }?.let { cta ->
                            Button({
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cta.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                onFinish(AnnouncementReceiptKind.Clicked)
                            }) { Text(cta.label) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun markdownText(source: String): AnnotatedString {
    val linkColor = MaterialTheme.colorScheme.primary
    return buildAnnotatedString {
        for (span in InlineMarkdown.parse(source)) {
            when (span.style) {
                InlineMarkdown.Style.Plain -> append(span.text)
                InlineMarkdown.Style.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
                InlineMarkdown.Style.Italic -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(span.text) }
                InlineMarkdown.Style.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(span.text) }
                InlineMarkdown.Style.Link -> withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) { append(span.text) }
            }
        }
    }
}
