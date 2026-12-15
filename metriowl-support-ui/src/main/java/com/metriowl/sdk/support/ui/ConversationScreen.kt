package com.metriowl.sdk.support.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.metriowl.sdk.support.Conversation
import com.metriowl.sdk.support.ConversationRating
import com.metriowl.sdk.support.ConversationStatus
import com.metriowl.sdk.support.Message
import com.metriowl.sdk.support.MessageAuthor
import com.metriowl.sdk.support.MessageDraft
import com.metriowl.sdk.support.MessageSubmission
import com.metriowl.sdk.support.PendingMessage
import com.metriowl.sdk.support.SupportCenter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** An acknowledgement reloads the conversation list. Do not acknowledge the same reply again on that reload. */
internal fun Conversation.unreadReplyId(): String? =
    if (unread > 0) messages.lastOrNull { it.author == MessageAuthor.Team }?.id else null

/** One conversation: the messages, a rating after it is resolved, and the box to reply. */
@Composable
internal fun ConversationScreen(id: String, modifier: Modifier = Modifier) {
    val center = SupportCenter.shared
    var conversation by remember(id) { mutableStateOf<Conversation?>(null) }
    var loadError by remember(id) { mutableStateOf<Throwable?>(null) }
    var text by remember(id) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<Throwable?>(null) }
    val images = remember(id) { mutableStateListOf<PickedImage>() }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val pending = SupportModel.pending.filter { it.conversationId == id }

    val preview = SupportModel.state?.conversations?.firstOrNull { it.id == id }
    LaunchedEffect(id, SupportModel.revision, preview) {
        try {
            conversation = center.conversation(id)
            loadError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e
        }
    }
    val unreadReplyId = conversation?.unreadReplyId()
    LaunchedEffect(id, unreadReplyId) {
        if (unreadReplyId != null) center.markRead(id)
    }
    LaunchedEffect(conversation?.messages?.size, pending.size) {
        val count = (conversation?.messages?.size ?: 0) + pending.size
        if (count > 0) listState.animateScrollToItem(count - 1)
    }

    Column(modifier.fillMaxSize()) {
        val current = conversation
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (current == null) {
                loadError?.let { Text(errorText(it), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
            } else {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(current.messages, key = { it.id }) { MessageBubble(it) }
                    items(pending, key = { "p" + it.id }) { PendingBubble(it, onDiscard = { center.discardPending(it.id) }) }
                    if (current.status == ConversationStatus.Resolved && current.rating == null) item {
                        RatingRow { rating -> scope.launch { runCatching { center.rate(id, rating); conversation = center.conversation(id) } } }
                    }
                }
            }
        }
        sendError?.let { Text(errorText(it), Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Column(Modifier.fillMaxWidth().padding(8.dp)) {
            PickedImagesRow(images)
            Row(verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(text, { text = it.limitCodePoints(SupportCenter.MAX_BODY) }, Modifier.weight(1f), maxLines = 5,
                    placeholder = { Text(stringResource(R.string.metriowl_message)) })
                IconButton(
                    onClick = {
                        sending = true
                        sendError = null
                        scope.launch {
                            try {
                                val draft = MessageDraft(text, images.map { it.toDraft() })
                                val result = center.send(draft, id)
                                text = ""
                                images.clear()
                                if (result is MessageSubmission.Sent) conversation = center.conversation(id)
                            } catch (e: Exception) {
                                sendError = e
                            } finally {
                                sending = false
                            }
                        }
                    },
                    enabled = !sending && hasDraftContent(text, images)
                ) { Icon(Icons.AutoMirrored.Filled.Send, stringResource(R.string.metriowl_send)) }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: Message) {
    val mine = message.author == MessageAuthor.User
    val system = message.author == MessageAuthor.System
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (system) Alignment.CenterHorizontally else if (mine) Alignment.End else Alignment.Start) {
        if (system) {
            Text(message.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val shape = RoundedCornerShape(18.dp, 18.dp, if (mine) 4.dp else 18.dp, if (mine) 18.dp else 4.dp)
            Column(
                Modifier.widthIn(max = 320.dp).background(if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer, shape).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!mine) Text(stringResource(R.string.metriowl_team), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                for (attachment in message.attachments) ServerImage(attachment.url, contentDescription = stringResource(R.string.metriowl_picture))
                if (message.body.isNotBlank()) Text(message.body)
            }
            Text(formatTime(message.createdAt), Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PendingBubble(item: PendingMessage, onDiscard: () -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Column(Modifier.widthIn(max = 320.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp)).padding(12.dp)) {
            Text(item.body.ifBlank { stringResource(R.string.metriowl_picture) })
        }
        val failure = item.failureDetail
        Text(failure ?: stringResource(R.string.metriowl_waiting_send), Modifier.padding(6.dp), style = MaterialTheme.typography.labelSmall,
            color = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        if (failure != null) OutlinedButton(onDiscard) { Text(stringResource(R.string.metriowl_delete)) }
    }
}

@Composable
private fun RatingRow(onRate: (ConversationRating) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.metriowl_did_this_help))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ onRate(ConversationRating.Helpful) }) { Text(stringResource(R.string.metriowl_yes)) }
            OutlinedButton({ onRate(ConversationRating.NotHelpful) }) { Text(stringResource(R.string.metriowl_no)) }
        }
        Spacer(Modifier.padding(2.dp))
    }
}
