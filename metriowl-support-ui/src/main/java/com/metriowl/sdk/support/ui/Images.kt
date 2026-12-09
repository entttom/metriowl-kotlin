package com.metriowl.sdk.support.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metriowl.sdk.support.ImageSanitizer
import com.metriowl.sdk.support.SupportCenter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Decodes a picture of the server (already cleaned there) down to a size that fits a chat bubble. */
internal suspend fun loadServerImage(path: String, maxEdge: Int = 1024): Bitmap? = withContext(Dispatchers.IO) {
    runCatching { ImageSanitizer.decodeUpright(SupportCenter.shared.data(path), maxEdge) }.getOrNull()
}

/** Reads the bytes of a picture the user chose (photo picker, camera, screenshot). */
internal suspend fun readUri(context: Context, uri: Uri, limitBytes: Int = 25_000_000): ByteArray? = withContext(Dispatchers.IO) {
    runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size > limitBytes) null else bytes
        }
    }.getOrNull()
}

/** A picture that lives on the server: shown after it has been loaded. */
@Composable
internal fun ServerImage(path: String, modifier: Modifier = Modifier, height: Dp = 180.dp, contentDescription: String? = null, contentScale: ContentScale = ContentScale.Fit) {
    var bitmap by remember(path) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(path) { mutableStateOf(false) }
    LaunchedEffect(path) {
        bitmap = loadServerImage(path)
        failed = bitmap == null
    }
    Box(modifier.heightIn(max = height).clip(RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
        val shown = bitmap
        if (shown != null) Image(shown.asImageBitmap(), contentDescription, Modifier.fillMaxWidth().heightIn(max = height), contentScale = contentScale)
        else if (!failed) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
    }
}
