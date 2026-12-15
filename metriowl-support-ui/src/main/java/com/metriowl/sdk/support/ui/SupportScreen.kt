package com.metriowl.sdk.support.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.metriowl.sdk.support.Conversation
import com.metriowl.sdk.support.SupportCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

/** Width from which the list and the open conversation sit side by side. */
internal val ListDetailBreakpoint = 600.dp

private const val NEW = "new"

/**
 * "Help & Feedback": the list of conversations and the open conversation. On wide screens (tablets, landscape, unfolded
 * foldables) the list is on the left and the conversation on the right; on narrow ones one of them fills the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupportScreen(onClose: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val center = SupportCenter.shared
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var conversations by remember { mutableStateOf<List<Conversation>>(emptyList()) }
    var loadFailed by remember { mutableStateOf(false) }
    val prepared = SupportModel.preparedReport

    // The screen owns polling, whether embedded directly or opened through the messenger.
    LaunchedEffect(center) {
        if (!center.isConfigured) return@LaunchedEffect
        SupportModel.start()
        try {
            center.setChatOpen(true)
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { center.setChatOpen(false) }
        }
    }
    LaunchedEffect(SupportModel.revision, SupportModel.state?.conversations) {
        try {
            conversations = center.conversations()
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }
    LaunchedEffect(SupportModel.requestedConversationId) {
        SupportModel.requestedConversationId?.let { selected = it; SupportModel.requestedConversationId = null }
    }
    LaunchedEffect(prepared) { if (prepared != null) selected = NEW }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth >= ListDetailBreakpoint
        val detailTitle = when {
            selected == NEW -> stringResource(R.string.metriowl_new_conversation)
            selected != null -> conversations.firstOrNull { it.id == selected }?.let { it.subject?.takeIf(String::isNotBlank) ?: categoryLabel(it.category) } ?: stringResource(R.string.metriowl_conversation)
            else -> stringResource(R.string.metriowl_help_feedback)
        }
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = { Text(if (wide) stringResource(R.string.metriowl_help_feedback) else detailTitle) },
                navigationIcon = { if (!wide && selected != null) IconButton({ selected = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.metriowl_back)) } },
                actions = {
                    if (wide || selected == null) IconButton({ SupportModel.preparedReport = null; selected = NEW }) { Icon(Icons.Filled.Add, stringResource(R.string.metriowl_new_conversation)) }
                    if (onClose != null) IconButton(onClose) { Icon(Icons.Filled.Close, stringResource(R.string.metriowl_close)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
            )
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    ConversationList(conversations, selected, loadFailed, { selected = it }, Modifier.width(300.dp).fillMaxHeight())
                    Surface(Modifier.width(1.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.outlineVariant) {}
                    Detail(selected, detailTitle, prepared, onSent = { selected = it }, Modifier.weight(1f).fillMaxHeight())
                }
            } else if (selected == null) {
                ConversationList(conversations, null, loadFailed, { selected = it }, Modifier.fillMaxSize())
            } else {
                Detail(selected, detailTitle, prepared, onSent = { selected = it }, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun Detail(selected: String?, title: String, prepared: PreparedReport?, onSent: (String?) -> Unit, modifier: Modifier) {
    when (selected) {
        null -> Column(modifier.padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.metriowl_choose_conversation), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        NEW -> ComposeScreen(prepared, onSent = { id ->
            SupportModel.preparedReport = null
            onSent(id)
        }, modifier)
        else -> ConversationScreen(selected, modifier)
    }
}

@Composable
private fun ConversationList(conversations: List<Conversation>, selected: String?, loadFailed: Boolean, onSelect: (String) -> Unit, modifier: Modifier) {
    val pendingNew = SupportModel.pending.filter { it.conversationId == null }
    LazyColumn(modifier) {
        item { PushSettingsSection(); HorizontalDivider() }
        if (SupportModel.offersShake) item { MetriOwlShakeToggle(); HorizontalDivider() }
        if (conversations.isEmpty() && pendingNew.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.metriowl_no_conversations), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(if (loadFailed) R.string.metriowl_support_unavailable else R.string.metriowl_empty_hint),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(pendingNew, key = { "p" + it.id }) { item ->
            ListItem(
                headlineContent = { Text(item.subject?.takeIf { it.isNotBlank() } ?: item.body.ifBlank { stringResource(R.string.metriowl_picture) }, maxLines = 1) },
                supportingContent = { Text(item.failureDetail ?: stringResource(R.string.metriowl_waiting_send), maxLines = 1) },
                trailingContent = {
                    if (item.failureDetail != null) {
                        IconButton({ SupportCenter.shared.discardPending(item.id) }) {
                            Icon(Icons.Filled.Delete, stringResource(R.string.metriowl_delete))
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent)
            )
        }
        items(conversations, key = { it.id }) { conversation ->
            ListItem(
                modifier = Modifier.clickable { onSelect(conversation.id) },
                headlineContent = { Text(conversation.subject?.takeIf { it.isNotBlank() } ?: categoryLabel(conversation.category), maxLines = 1) },
                supportingContent = { Text(listOfNotNull(statusLabel(conversation.status), conversation.preview).joinToString(" · "), maxLines = 2) },
                trailingContent = { if (conversation.unread > 0) Badge { Text(conversation.unread.toString()) } },
                colors = ListItemDefaults.colors(containerColor = if (conversation.id == selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            )
            HorizontalDivider()
        }
    }
}
