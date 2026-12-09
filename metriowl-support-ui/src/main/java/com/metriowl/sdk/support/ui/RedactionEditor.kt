package com.metriowl.sdk.support.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.metriowl.sdk.support.ImageSanitizer
import com.metriowl.sdk.support.NormalizedRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** Turns a drag from [start] to [end] inside a picture of [size] into a rectangle in 0..1 coordinates; null when it is too small to matter. */
internal fun dragToRect(start: Offset, end: Offset, size: Size): NormalizedRect? {
    if (size.width <= 0f || size.height <= 0f) return null
    val left = (min(start.x, end.x) / size.width).coerceIn(0f, 1f)
    val right = (max(start.x, end.x) / size.width).coerceIn(0f, 1f)
    val top = (min(start.y, end.y) / size.height).coerceIn(0f, 1f)
    val bottom = (max(start.y, end.y) / size.height).coerceIn(0f, 1f)
    if (right - left < 0.01f || bottom - top < 0.01f) return null
    return NormalizedRect(left, top, right, bottom)
}

/**
 * Cover areas of a picture before it is sent (names, numbers). The covered areas are burnt into the pixels when the picture
 * is prepared for the upload, they are not a layer the receiver could remove.
 */
@Composable
internal fun RedactionEditor(data: ByteArray, initial: List<NormalizedRect>, onDone: (List<NormalizedRect>) -> Unit, onCancel: () -> Unit) {
    var bitmap by remember(data) { mutableStateOf<Bitmap?>(null) }
    val rects = remember(data) { mutableStateListOf<NormalizedRect>().also { it.addAll(initial) } }
    var drag by remember { mutableStateOf<Pair<Offset, Offset>?>(null) }
    LaunchedEffect(data) { bitmap = withContext(Dispatchers.Default) { ImageSanitizer.decodeUpright(data, 1600) } }

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.metriowl_cover_areas), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.metriowl_drag_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val shown = bitmap
                    if (shown != null) {
                        val description = stringResource(R.string.metriowl_picture_drag)
                        var size by remember { mutableStateOf(IntSize.Zero) }
                        Box(
                            Modifier.aspectRatio(shown.width.toFloat() / shown.height).semantics { contentDescription = description }
                                .pointerInput(shown) {
                                    detectDragGestures(
                                        onDragStart = { drag = it to it },
                                        onDrag = { change, _ -> drag = drag?.copy(second = change.position) },
                                        onDragEnd = {
                                            drag?.let { (a, b) -> dragToRect(a, b, Size(size.width.toFloat(), size.height.toFloat()))?.let(rects::add) }
                                            drag = null
                                        },
                                        onDragCancel = { drag = null }
                                    )
                                }
                        ) {
                            Image(shown.asImageBitmap(), null, Modifier.matchParentSize().also { }, contentScale = ContentScale.FillBounds)
                            Canvas(Modifier.matchParentSize()) {
                                size = IntSize(this.size.width.toInt(), this.size.height.toInt())
                                for (r in rects) {
                                    drawRect(Color.Black, Offset(r.left * this.size.width, r.top * this.size.height), Size(r.width * this.size.width, r.height * this.size.height))
                                }
                                drag?.let { (a, b) ->
                                    drawRect(Color.Black.copy(alpha = 0.6f), Offset(min(a.x, b.x), min(a.y, b.y)), Size(kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y)))
                                }
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row {
                        TextButton(onClick = { if (rects.isNotEmpty()) rects.removeAt(rects.lastIndex) }, enabled = rects.isNotEmpty()) { Text(stringResource(R.string.metriowl_undo)) }
                        TextButton(onClick = { rects.clear() }, enabled = rects.isNotEmpty()) { Text(stringResource(R.string.metriowl_clear_all)) }
                    }
                    Row {
                        TextButton(onClick = onCancel) { Text(stringResource(R.string.metriowl_cancel)) }
                        Button(onClick = { onDone(rects.toList()) }) { Text(stringResource(R.string.metriowl_done)) }
                    }
                }
            }
        }
    }
}
