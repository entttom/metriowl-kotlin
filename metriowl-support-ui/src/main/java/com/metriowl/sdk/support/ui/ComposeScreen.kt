package com.metriowl.sdk.support.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metriowl.sdk.support.ConversationCategory
import com.metriowl.sdk.support.ConversationSubmission
import com.metriowl.sdk.support.NewConversationDraft
import com.metriowl.sdk.support.SupportCenter
import kotlinx.coroutines.launch

/** Write a new conversation: kind, text, pictures, switch for diagnostics. */
@Composable
internal fun ComposeScreen(prepared: PreparedReport?, onSent: (conversationId: String?) -> Unit, modifier: Modifier = Modifier) {
    var category by rememberSaveable(prepared) { mutableStateOf(prepared?.category?.rawValue ?: ConversationCategory.Problem.rawValue) }
    var subject by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable(prepared) { mutableStateOf(prepared?.message.orEmpty()) }
    var diagnostics by rememberSaveable { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    val images = remember { mutableStateListOf<PickedImage>() }
    val scope = rememberCoroutineScope()
    LaunchedEffect(prepared) { prepared?.screenshot?.let { images.add(PickedImage(it)) } }

    Column(modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.metriowl_what_about), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (kind in ConversationCategory.allCases) {
                FilterChip(selected = category == kind.rawValue, onClick = { category = kind.rawValue }, label = { Text(categoryLabel(kind)) })
            }
        }
        OutlinedTextField(subject, { subject = it.limitCodePoints(SupportCenter.MAX_SUBJECT) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.metriowl_subject_optional)) })
        OutlinedTextField(body, { body = it.limitCodePoints(SupportCenter.MAX_BODY) }, Modifier.fillMaxWidth(), minLines = 5,
            label = { Text(stringResource(R.string.metriowl_your_message)) }, placeholder = { Text(stringResource(R.string.metriowl_describe_hint)) },
            supportingText = { Text(stringResource(R.string.metriowl_chars_counter, body.codePointCount(0, body.length), SupportCenter.MAX_BODY)) })
        Text(stringResource(R.string.metriowl_pictures), style = MaterialTheme.typography.titleSmall)
        PickedImagesRow(images)
        Text(stringResource(R.string.metriowl_pictures_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth().toggleable(value = diagnostics, role = Role.Switch, onValueChange = { diagnostics = it }),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.metriowl_send_diagnostics), Modifier.weight(1f))
            Switch(checked = diagnostics, onCheckedChange = null)
        }
        Text(stringResource(R.string.metriowl_diagnostics_footer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                sending = true
                error = null
                scope.launch {
                    try {
                        val draft = NewConversationDraft(ConversationCategory.of(category), body, subject, images.map { it.toDraft() }, diagnostics, prepared?.sessionId)
                        when (val result = SupportCenter.shared.createConversation(draft)) {
                            is ConversationSubmission.Sent -> onSent(result.conversation.id)
                            is ConversationSubmission.Queued -> onSent(null)
                        }
                    } catch (e: Exception) {
                        error = e
                    } finally {
                        sending = false
                    }
                }
            },
            enabled = !sending && hasDraftContent(body, images),
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.metriowl_send)) }
    }
}
