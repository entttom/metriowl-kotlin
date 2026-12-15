package com.metriowl.sdk.support.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.metriowl.sdk.support.ConversationCategory
import com.metriowl.sdk.support.ConversationStatus
import com.metriowl.sdk.support.DraftImage
import com.metriowl.sdk.support.ImageSanitizer
import com.metriowl.sdk.support.NormalizedRect
import com.metriowl.sdk.support.SupportCenter
import com.metriowl.sdk.support.SupportError
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.util.Date

/** A picture the user picked and the areas covered so far. */
internal class PickedImage(val data: ByteArray, var redactions: List<NormalizedRect> = emptyList()) {
    fun toDraft() = DraftImage(data, redactions)
}

/** Match the support API: a picture is valid on its own, and lengths are measured in code points. */
internal fun hasDraftContent(body: String, images: List<PickedImage>) = body.isNotBlank() || images.isNotEmpty()

internal fun String.limitCodePoints(limit: Int): String =
    if (length <= limit || codePointCount(0, length) <= limit) this else substring(0, offsetByCodePoints(0, limit))

@Composable
internal fun categoryLabel(category: ConversationCategory): String = when (category) {
    ConversationCategory.Problem -> stringResource(R.string.metriowl_problem)
    ConversationCategory.Bug -> stringResource(R.string.metriowl_bug)
    ConversationCategory.Idea -> stringResource(R.string.metriowl_idea)
    ConversationCategory.Question -> stringResource(R.string.metriowl_question)
    else -> stringResource(R.string.metriowl_conversation)
}

@Composable
internal fun statusLabel(status: ConversationStatus): String = when (status) {
    ConversationStatus.WaitingForUser -> stringResource(R.string.metriowl_reply_received)
    ConversationStatus.Resolved -> stringResource(R.string.metriowl_resolved)
    else -> stringResource(R.string.metriowl_open)
}

@Composable
internal fun errorText(error: Throwable): String = when (error) {
    is SupportError.Api -> error.detail.ifBlank { stringResource(R.string.metriowl_error) }
    is SupportError.InvalidImage -> stringResource(R.string.metriowl_picture_unreadable)
    is SupportError.Transport -> stringResource(R.string.metriowl_support_unavailable)
    else -> stringResource(R.string.metriowl_error)
}

internal fun formatTime(instant: Instant): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date.from(instant))

/** The row of pictures of a message that is being written, with the button to add and the editor to cover areas. */
@Composable
internal fun PickedImagesRow(images: SnapshotStateList<PickedImage>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf<PickedImage?>(null) }
    var unreadable by remember { mutableStateOf(false) }
    val room = SupportCenter.MAX_IMAGES - images.size
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(SupportCenter.MAX_IMAGES)) { uris: List<Uri> ->
        scope.launch {
            for (uri in uris.take(room.coerceAtLeast(0))) {
                val data = readUri(context, uri)
                if (data != null && ImageSanitizer.decodeUpright(data, 64) != null) images.add(PickedImage(data)) else unreadable = true
            }
        }
    }
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        itemsIndexed(images) { index, image ->
            val thumbnail by remember(image) { mutableStateOf<Bitmap?>(ImageSanitizer.decodeUpright(image.data, 256)) }
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(10.dp)).clickable { editing = image }) {
                thumbnail?.let { Image(it.asImageBitmap(), stringResource(R.string.metriowl_edit_picture), Modifier.size(72.dp), contentScale = ContentScale.Crop) }
                IconButton({ images.removeAt(index) }, Modifier.align(Alignment.TopEnd).size(28.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.metriowl_remove), tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp))
                }
            }
        }
        if (room > 0) item {
            IconButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                Icon(Icons.Filled.AddPhotoAlternate, stringResource(R.string.metriowl_add_picture))
            }
        }
    }
    editing?.let { image ->
        RedactionEditor(image.data, image.redactions, onDone = { image.redactions = it; editing = null }, onCancel = { editing = null })
    }
}
