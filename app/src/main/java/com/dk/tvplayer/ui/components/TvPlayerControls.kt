package com.dk.tvplayer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Bottom playback control bar shown over the video surface. Sits on a gradient
 * scrim (rather than a flat translucent rectangle) so it stays legible over bright
 * video content without hard-cutting the picture, and the play/pause button gets a
 * filled tonal "pill" so it reads as the primary action against the smaller
 * secondary transport buttons either side of it.
 */
@Composable
fun TvPlayerControls(
    isPlaying: Boolean,
    onPlayPause: () -> Unit,
    onNextChannel: () -> Unit,
    onPreviousChannel: () -> Unit,
    onAspectRatio: () -> Unit,
    onAudioTracks: () -> Unit,
    modifier: Modifier = Modifier,
    // Sound boost (up to 200 %): opens the sound sheet; -/+ change the boost in 10 % steps.
    boostPercent: Int = 100,
    onSound: (() -> Unit)? = null,
    onBoostDown: (() -> Unit)? = null,
    onBoostUp: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))
                )
            )
            .padding(vertical = 20.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TransportButton(
            icon = Icons.Default.SkipPrevious,
            contentDescription = "Previous Channel",
            onClick = onPreviousChannel,
            size = 56.dp,
            iconSize = 32.dp
        )

        PlayPauseButton(isPlaying = isPlaying, onClick = onPlayPause)

        TransportButton(
            icon = Icons.Default.SkipNext,
            contentDescription = "Next Channel",
            onClick = onNextChannel,
            size = 56.dp,
            iconSize = 32.dp
        )

        Box(modifier = Modifier.size(width = 24.dp, height = 1.dp))

        TransportButton(
            icon = Icons.Default.AspectRatio,
            contentDescription = "Aspect Ratio",
            onClick = onAspectRatio,
            size = 52.dp,
            iconSize = 28.dp
        )

        TransportButton(
            icon = Icons.Default.Audiotrack,
            contentDescription = "Audio Tracks",
            onClick = onAudioTracks,
            size = 52.dp,
            iconSize = 28.dp
        )

        if (onSound != null) {
            TransportButton(
                icon = Icons.Default.VolumeUp,
                contentDescription = "Sound boost and effects",
                onClick = onSound,
                size = 52.dp,
                iconSize = 28.dp
            )
        }
        if (onBoostDown != null && onBoostUp != null) {
            TransportButton(
                icon = Icons.Default.Remove,
                contentDescription = "Lower volume boost",
                onClick = onBoostDown,
                size = 44.dp,
                iconSize = 24.dp
            )
            Text(
                text = "$boostPercent%",
                color = if (boostPercent > 100) Color(0xFFFFA726) else Color.White,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            TransportButton(
                icon = Icons.Default.Add,
                contentDescription = "Raise volume boost",
                onClick = onBoostUp,
                size = 44.dp,
                iconSize = 24.dp
            )
        }
    }
}

@Composable
private fun PlayPauseButton(isPlaying: Boolean, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .size(64.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .border(
                width = if (isFocused) 3.dp else 0.dp,
                color = Color.White,
                shape = CircleShape
            )
            .onFocusChanged { isFocused = it.isFocused },
        contentAlignment = Alignment.Center
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(64.dp)) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = "Play/Pause",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

@Composable
private fun TransportButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp,
    iconSize: androidx.compose.ui.unit.Dp
) {
    var isFocused by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (isFocused) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .border(width = if (isFocused) 2.dp else 0.dp, color = Color.White, shape = CircleShape)
            .onFocusChanged { isFocused = it.isFocused },
        contentAlignment = Alignment.Center
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(size)) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White,
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
