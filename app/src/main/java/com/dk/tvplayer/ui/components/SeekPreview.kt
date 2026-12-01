package com.dk.tvplayer.ui.components

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/** Grabs single frames from a local video for the seek-bar preview (one retriever, reused). */
private object SeekPreviewLoader {
    private val lock = Mutex()
    private var retriever: MediaMetadataRetriever? = null
    private var path: String? = null

    suspend fun frameAt(filePath: String, positionMs: Long): Bitmap? = lock.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                if (retriever == null || path != filePath) {
                    runCatching { retriever?.release() }
                    retriever = MediaMetadataRetriever().also { it.setDataSource(filePath) }
                    path = filePath
                }
                val timeUs = positionMs * 1000L
                val r = retriever!!
                if (Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 180)
                } else {
                    r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                        Bitmap.createScaledBitmap(it, 320, 180, true)
                    }
                }
            }.getOrNull()
        }
    }

    fun release() {
        runCatching { retriever?.release() }
        retriever = null
        path = null
    }
}

/** Small thumbnail + time shown above the seek bar while it is being dragged (local files only). */
@Composable
fun SeekPreview(filePath: String, positionMs: Long, modifier: Modifier = Modifier) {
    DisposableEffect(filePath) { onDispose { SeekPreviewLoader.release() } }

    // Re-grab at most every 2 s of video, and only once the finger has paused briefly.
    val bucket = positionMs / 2000L
    val frame by produceState<Bitmap?>(initialValue = null, filePath, bucket) {
        delay(120)
        SeekPreviewLoader.frameAt(filePath, bucket * 2000L)?.let { value = it }
    }

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black)
                .size(width = 160.dp, height = 90.dp)
        ) {
            frame?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(width = 160.dp, height = 90.dp)
                )
            }
        }
        val total = positionMs.coerceAtLeast(0L) / 1000L
        Text(
            text = if (total >= 3600) {
                String.format(Locale.US, "%d:%02d:%02d", total / 3600, (total / 60) % 60, total % 60)
            } else {
                String.format(Locale.US, "%d:%02d", total / 60, total % 60)
            },
            color = Color.White
        )
    }
}
