package com.dk.tvplayer.ui.home

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.dk.tvplayer.util.RecentStreams

private enum class AddMode(val label: String) { STREAM("Stream"), PLAYLIST("M3U playlist"), XTREAM("Xtream login") }

private val STREAM_SCHEMES = setOf("http", "https", "rtmp", "rtmps", "rtsp", "udp", "rtp")

/** Adds "host/path" style input the way people paste it: no scheme means http. */
private fun normalizeUrl(input: String): String {
    val t = input.trim()
    return when {
        t.isEmpty() -> t
        t.contains("://") -> t
        t.startsWith("//") -> "http:$t"
        else -> "http://$t"
    }
}

/** Null when [url] is usable, otherwise a short explanation of what is wrong with it. */
private fun validateUrl(url: String, playlist: Boolean): String? {
    val uri = runCatching { Uri.parse(url) }.getOrNull()
    val scheme = uri?.scheme?.lowercase()
    if (uri == null || scheme == null || uri.host.isNullOrBlank()) return "That doesn't look like a valid link."
    if (playlist && scheme != "http" && scheme != "https") return "Playlist links must start with http:// or https://"
    if (!playlist && scheme !in STREAM_SCHEMES) return "Unsupported link type \"$scheme://\"."
    return null
}

private fun looksLikePlaylistUrl(raw: String): Boolean {
    val trimmed = raw.trim()
    val path = trimmed.substringBefore('?')
    val query = trimmed.substringAfter('?', "").lowercase()
    return (path.endsWith(".m3u", ignoreCase = true) && !path.endsWith(".m3u8", ignoreCase = true)) ||
        query.contains("type=m3u") || query.contains("output=m3u") || query.contains("format=m3u")
}

/** Turns raw network / HTTP failures into something a person can act on. */
private fun friendlyError(raw: String?): String {
    val m = raw.orEmpty()
    return when {
        m.contains("401") || m.contains("403") ->
            "The server refused the request ($m). Check the username/password, or the provider may block this app."
        m.contains("404") -> "The server has no playlist at that address (HTTP 404). Check the link."
        m.contains("resolve host", ignoreCase = true) || m.contains("UnknownHost", ignoreCase = true) ->
            "Can't reach that server. Check the address and your internet connection."
        m.contains("timeout", ignoreCase = true) || m.contains("timed out", ignoreCase = true) ->
            "The server took too long to answer. Try again, or check the link."
        m.isBlank() -> "Couldn't load the playlist."
        else -> m
    }
}

private fun hostOf(url: String): String = runCatching { Uri.parse(url).host }.getOrNull() ?: url

private fun suggestedName(url: String): String {
    val last = url.substringBefore('?').trimEnd('/').substringAfterLast('/')
    val base = last.substringBeforeLast('.', last)
    return if (base.isNotBlank() && base.length < 40 && base != hostOf(url)) base else hostOf(url)
}

/**
 * Add a network stream or an IPTV playlist. One bottom sheet, three ways in:
 * a single stream link, an M3U playlist link, or an Xtream-codes login (server + username +
 * password). Paste button, auto-detects playlist links, fixes a missing "http://", shows progress
 * while a playlist loads and keeps the sheet open with a clear message if it fails, and
 * remembers recent sources for one-tap re-adding.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewStreamDialog(
    onDismiss: () -> Unit,
    onConfirm: (name: String, url: String) -> Unit,
    onLoadAsPlaylist: ((url: String, onResult: (success: Boolean, error: String?) -> Unit) -> Unit)? = null,
    onPlayNow: ((name: String, url: String) -> Unit)? = null
) {
    val context = LocalContext.current
    val canLoadPlaylist = onLoadAsPlaylist != null
    val modes = if (canLoadPlaylist) AddMode.values().toList() else listOf(AddMode.STREAM)

    var mode by remember { mutableStateOf(AddMode.STREAM) }
    var url by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val recents = remember { mutableStateListOf<RecentStreams.Entry>().apply { addAll(RecentStreams.load(context)) } }
    val firstField = remember { FocusRequester() }

    // Pasting a playlist link flips to the playlist tab by itself.
    LaunchedEffect(url) {
        if (mode == AddMode.STREAM && canLoadPlaylist && looksLikePlaylistUrl(url)) mode = AddMode.PLAYLIST
    }
    LaunchedEffect(mode) { runCatching { firstField.requestFocus() } }

    fun paste(): String? = runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
    }.getOrNull()

    fun buildXtreamUrl(): String? {
        val s = normalizeUrl(server).trimEnd('/')
        if (server.isBlank() || user.isBlank() || pass.isBlank()) {
            error = "Enter the server, username and password."
            return null
        }
        validateUrl(s, playlist = true)?.let { error = it; return null }
        val u = Uri.encode(user.trim())
        val p = Uri.encode(pass.trim())
        return "$s/get.php?username=$u&password=$p&type=m3u_plus&output=ts"
    }

    fun submit(playNow: Boolean = false) {
        if (loading) return
        error = null
        when (mode) {
            AddMode.STREAM -> {
                val link = normalizeUrl(url)
                validateUrl(link, playlist = false)?.let { error = it; return }
                val finalName = name.ifBlank { suggestedName(link) }
                RecentStreams.add(context, RecentStreams.Entry(finalName, link, false))
                if (playNow && onPlayNow != null) onPlayNow(finalName, link) else onConfirm(finalName, link)
            }
            AddMode.PLAYLIST, AddMode.XTREAM -> {
                val link = if (mode == AddMode.XTREAM) buildXtreamUrl() ?: return else normalizeUrl(url)
                validateUrl(link, playlist = true)?.let { error = it; return }
                loading = true
                onLoadAsPlaylist?.invoke(link) { ok, err ->
                    loading = false
                    if (ok) {
                        RecentStreams.add(
                            context,
                            RecentStreams.Entry(hostOf(link), link, true)
                        )
                        onDismiss()
                    } else {
                        error = friendlyError(err)
                    }
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!loading) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding()
        ) {
            Text(
                text = when (mode) {
                    AddMode.STREAM -> "Add network stream"
                    AddMode.PLAYLIST -> "Add M3U playlist"
                    AddMode.XTREAM -> "Xtream login"
                },
                style = MaterialTheme.typography.headlineSmall
            )
            Spacer(Modifier.height(12.dp))

            if (modes.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    modes.forEach { m ->
                        FilterChip(
                            selected = mode == m,
                            onClick = { mode = m; error = null },
                            enabled = !loading,
                            label = { Text(m.label) }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            if (mode == AddMode.XTREAM) {
                OutlinedTextField(
                    value = server,
                    onValueChange = { server = it; error = null },
                    label = { Text("Server (e.g. http://provider.com:8080)") },
                    singleLine = true,
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    trailingIcon = {
                        IconButton(onClick = { paste()?.let { server = it; error = null } }) {
                            Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(firstField)
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it; error = null },
                    label = { Text("Username") },
                    singleLine = true,
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it; error = null },
                    label = { Text("Password") },
                    singleLine = true,
                    enabled = !loading,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    label = { Text(if (mode == AddMode.PLAYLIST) "M3U playlist URL" else "Stream URL (HLS / M3U8 / MP4 / RTMP …)") },
                    placeholder = { Text(if (mode == AddMode.PLAYLIST) "https://example.com/playlist.m3u" else "https://example.com/live/stream.m3u8") },
                    isError = error != null,
                    singleLine = true,
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri,
                        imeAction = if (mode == AddMode.STREAM) ImeAction.Next else ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        if (url.isNotEmpty()) {
                            IconButton(onClick = { url = ""; error = null }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear")
                            }
                        } else {
                            IconButton(onClick = { paste()?.let { url = it; error = null } }) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = "Paste")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(firstField)
                )
                if (mode == AddMode.STREAM) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Name (optional)") },
                        placeholder = {
                            val link = normalizeUrl(url)
                            Text(if (link.isBlank()) "Network Stream" else suggestedName(link))
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            error?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Text(
                text = when (mode) {
                    AddMode.STREAM -> "Add a single channel or video link. A missing http:// is added for you."
                    AddMode.PLAYLIST -> "Loads every channel in the list — find them under Videos → IPTV Channels. " +
                        "This replaces the current IPTV list."
                    AddMode.XTREAM -> "Builds the playlist link from your provider login and loads all channels. " +
                        "This replaces the current IPTV list."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            if (recents.isNotEmpty() && !loading) {
                Spacer(Modifier.height(16.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Recent", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        recents.toList().forEach { RecentStreams.remove(context, it.url) }
                        recents.clear()
                    }) { Text("Clear") }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    recents.forEach { r ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                error = null
                                url = r.url
                                name = if (r.isPlaylist) "" else r.name
                                mode = if (r.isPlaylist && canLoadPlaylist) AddMode.PLAYLIST else AddMode.STREAM
                            },
                            label = { Text(if (r.isPlaylist) "M3U · ${hostOf(r.url)}" else "${r.name} · ${hostOf(r.url)}", maxLines = 1) }
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss, enabled = !loading) { Text("Cancel") }
                if (mode == AddMode.STREAM) {
                    if (onPlayNow != null) {
                        OutlinedButton(onClick = { submit(playNow = true) }) { Text("Play now") }
                    }
                    Button(onClick = { submit() }) { Text("Add") }
                } else {
                    Button(onClick = { submit() }, enabled = !loading) {
                        if (loading) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.size(8.dp))
                            Text("Loading channels…")
                        } else {
                            Text("Load playlist")
                        }
                    }
                }
            }
        }
    }
}
