package com.dk.tvplayer.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dk.tvplayer.data.local.HistoryEntity
import com.dk.tvplayer.data.local.StreamEntity
import com.dk.tvplayer.data.local.TvChannelEntity
import com.dk.tvplayer.ui.TvPlayerViewModel
import com.dk.tvplayer.ui.theme.DkShapes
import com.dk.tvplayer.ui.theme.DkSpacing
import kotlinx.coroutines.launch

/**
 * The app's primary landing tab: continue watching, quick actions, favorite channels,
 * and saved streams. Previously this content was tucked away behind Settings as a
 * "History & Saved Streams" detail screen — it's the natural home screen instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeHubScreen(
    viewModel: TvPlayerViewModel,
    onPlayMedia: (url: String, title: String, isLive: Boolean) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenPlaylists: () -> Unit
) {
    val state by viewModel.uiState.collectAsState()
    var showDialog by remember { mutableStateOf(false) }
    val snackbarHostState = remember { androidx.compose.material3.SnackbarHostState() }
    val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()

    // "Show missing media" off hides history entries whose local file has been deleted.
    val showMissingMedia by com.dk.tvplayer.util.UiPrefs.showMissingMedia.collectAsState()
    val visibleHistory = remember(state.history, showMissingMedia) {
        // distinctBy: the same URL can appear more than once in history, and it is used as
        // the LazyRow key — a duplicate key crashes the whole screen.
        (if (showMissingMedia) state.history
        else state.history.filter { it.mediaUrl.startsWith("http") || java.io.File(it.mediaUrl).exists() })
            .distinctBy { it.mediaUrl }
    }

    // "Show last playlist tip": once per app start, offer to resume what was playing last.
    val showLastTip by com.dk.tvplayer.util.UiPrefs.showLastPlaylistTip.collectAsState()
    LaunchedEffect(visibleHistory, showLastTip) {
        if (!showLastTip || viewModel.resumeTipShown || state.appSettings.incognitoMode) return@LaunchedEffect
        val last = visibleHistory.firstOrNull {
            !it.isLiveStream && it.durationMs > 0 && it.lastPositionMs > 5_000 &&
                it.lastPositionMs < it.durationMs * 0.95 &&
                (it.mediaUrl.startsWith("http") || java.io.File(it.mediaUrl).exists())
        } ?: return@LaunchedEffect
        viewModel.resumeTipShown = true
        val secs = last.lastPositionMs / 1000
        val result = snackbarHostState.showSnackbar(
            message = "Resume \"${last.title}\" from ${secs / 60}:${"%02d".format(secs % 60)}?",
            actionLabel = "Resume",
            duration = androidx.compose.material3.SnackbarDuration.Long
        )
        if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) {
            onPlayMedia(last.mediaUrl, last.title, false)
        }
    }

    if (showDialog) {
        NewStreamDialog(
            onDismiss = { showDialog = false },
            onConfirm = { name, url ->
                viewModel.addCustomStream(name, url)
                showDialog = false
            },
            onLoadAsPlaylist = { url, done ->
                // The sheet stays open (with a spinner) until this finishes; on failure it shows
                // the error inline so the link can be fixed without retyping everything.
                var channelCount = 0
                viewModel.importM3uFromUrl(
                    url,
                    onComplete = { success, error ->
                        done(success, error)
                        if (success) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    "Loaded $channelCount channels — find them under Videos → IPTV Channels"
                                )
                            }
                        }
                    },
                    onLoaded = { channelCount = it }
                )
            },
            onPlayNow = { name, url ->
                showDialog = false
                val vodExtensions = listOf(".mp4", ".mkv", ".avi", ".mov", ".webm", ".mp3", ".m4a", ".flac")
                val isVod = vodExtensions.any { url.substringBefore('?').endsWith(it, ignoreCase = true) }
                onPlayMedia(url, name, !isVod)
            }
        )
    }

    val favoriteChannels = remember(state.channels, state.favoriteChannelIds) {
        state.channels.filter { state.favoriteChannelIds.contains(it.channelId) }
    }

    Scaffold(
        snackbarHost = { androidx.compose.material3.SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showDialog = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("New Stream") }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(vertical = 16.dp, horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp)
        ) {
            item {
                HomeHeader()
            }

            item {
                QuickActionsRow(
                    onOpenDownloads = onOpenDownloads,
                    onOpenPlaylists = onOpenPlaylists,
                    onNewStream = { showDialog = true }
                )
            }

            if (visibleHistory.isNotEmpty()) {
                item {
                    SectionHeader("Continue Watching")
                    Spacer(modifier = Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(visibleHistory, key = { it.mediaUrl }) { historyItem ->
                            HistoryCard(
                                history = historyItem,
                                onClick = { onPlayMedia(historyItem.mediaUrl, historyItem.title, false) }
                            )
                        }
                    }
                }
            }

            if (favoriteChannels.isNotEmpty()) {
                item {
                    SectionHeader("Favorite Channels")
                    Spacer(modifier = Modifier.height(12.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(favoriteChannels, key = { it.id }) { channel ->
                            FavoriteChannelCard(
                                channel = channel,
                                onClick = {
                                    viewModel.selectChannel(channel)
                                    onPlayMedia(channel.streamUrl, channel.name, true)
                                }
                            )
                        }
                    }
                }
            }

            item { SectionHeader("Saved Streams & IPTV") }

            if (state.customStreams.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = DkShapes.large,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.LiveTv,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Column {
                                Text(
                                    text = "No custom streams saved yet",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = "Tap '+ New Stream' to add direct HLS, MP4 or RTMP streams.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            } else {
                items(state.customStreams, key = { it.id }) { stream ->
                    StreamRowItem(
                        modifier = Modifier.animateItem(),
                        stream = stream,
                        onPlay = { onPlayMedia(stream.streamUrl, stream.name, false) },
                        onDelete = { viewModel.deleteCustomStream(stream) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeHeader() {
    // Re-evaluated every 30 s and whenever the app returns to the foreground, so
    // "Good evening" turns into "Good night" without leaving the screen.
    var hour by remember { mutableIntStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(30_000)
            hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    }
    val greeting = when (hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Good night"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(DkShapes.large)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.tertiaryContainer
                    )
                )
            )
            .padding(horizontal = DkSpacing.lg, vertical = DkSpacing.lg)
    ) {
        Text(
            text = greeting,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "What are we watching today?",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(text = title, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun QuickActionsRow(
    onOpenDownloads: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onNewStream: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        QuickActionCard(
            icon = Icons.Default.PlaylistPlay,
            label = "Playlists",
            onClick = onOpenPlaylists,
            modifier = Modifier.weight(1f)
        )
        QuickActionCard(
            icon = Icons.Default.Download,
            label = "Downloads",
            onClick = onOpenDownloads,
            modifier = Modifier.weight(1f)
        )
        QuickActionCard(
            icon = Icons.Default.Add,
            label = "New Stream",
            onClick = onNewStream,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickActionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        shape = DkShapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun HistoryCard(history: HistoryEntity, onClick: () -> Unit) {
    val progress = if (history.durationMs > 0) {
        (history.lastPositionMs.toFloat() / history.durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Card(
        onClick = onClick,
        modifier = Modifier.size(width = 220.dp, height = 128.dp),
        shape = DkShapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.size(6.dp))
                Text(
                    text = history.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall
                )
            }
            Column {
                if (progress > 0f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(DkShapes.pill),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                Text(
                    text = historySubtitle(history, progress),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** "12 min left" for partly-watched items, otherwise the file/host name instead of a raw URL. */
private fun historySubtitle(history: HistoryEntity, progress: Float): String {
    if (progress > 0f && progress < 0.98f && history.durationMs > 0) {
        val minsLeft = ((history.durationMs - history.lastPositionMs) / 60_000L).coerceAtLeast(1L)
        return if (minsLeft >= 60) "${minsLeft / 60} h ${minsLeft % 60} min left" else "$minsLeft min left"
    }
    val url = history.mediaUrl
    return if (url.startsWith("http")) {
        runCatching { android.net.Uri.parse(url).host }.getOrNull() ?: url
    } else {
        url.substringAfterLast('/')
    }
}

@Composable
private fun FavoriteChannelCard(channel: TvChannelEntity, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.size(width = 156.dp, height = 96.dp),
        shape = DkShapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = channel.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleSmall
                )
            }
        }
    }
}

@Composable
fun StreamRowItem(
    stream: StreamEntity,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        onClick = onPlay,
        modifier = modifier.fillMaxWidth(),
        shape = DkShapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(DkShapes.medium)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.LiveTv,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.size(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stream.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stream.streamUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete Stream",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
