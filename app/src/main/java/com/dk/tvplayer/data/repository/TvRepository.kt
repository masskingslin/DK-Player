package com.dk.tvplayer.data.repository

import com.dk.tvplayer.data.local.BookmarkDao
import com.dk.tvplayer.data.local.BookmarkEntity
import com.dk.tvplayer.data.local.HistoryDao
import com.dk.tvplayer.data.local.HistoryEntity
import com.dk.tvplayer.data.local.LocalAudioItem
import com.dk.tvplayer.data.local.LocalAudioScanner
import com.dk.tvplayer.data.local.LocalVideoItem
import com.dk.tvplayer.data.local.LocalVideoScanner
import com.dk.tvplayer.data.local.PlaylistDao
import com.dk.tvplayer.data.local.PlaylistEntity
import com.dk.tvplayer.data.local.PlaylistItemEntity
import com.dk.tvplayer.data.local.StreamDao
import com.dk.tvplayer.data.local.StreamEntity
import com.dk.tvplayer.data.local.TvChannelDao
import com.dk.tvplayer.data.local.TvChannelEntity
import com.dk.tvplayer.data.local.TvEpgDao
import com.dk.tvplayer.data.local.TvEpgProgramEntity
import com.dk.tvplayer.data.local.VideoGroupDao
import com.dk.tvplayer.data.local.VideoGroupEntity
import com.dk.tvplayer.data.local.LocalVideoMetaEntity
import com.dk.tvplayer.data.parser.M3uEntry
import com.dk.tvplayer.data.parser.M3uParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.InputStream

class TvRepository(
    private val channelDao: TvChannelDao,
    private val epgDao: TvEpgDao,
    private val historyDao: HistoryDao,
    private val streamDao: StreamDao,
    private val playlistDao: PlaylistDao,
    private val videoScanner: LocalVideoScanner,
    private val audioScanner: LocalAudioScanner,
    private val videoGroupDao: VideoGroupDao,
    private val bookmarkDao: BookmarkDao
) {
    fun getAllChannels(): Flow<List<TvChannelEntity>> = channelDao.getAllChannels()
    fun getAllGroups(): Flow<List<String>> = channelDao.getAllGroups()
    fun getPrograms(channelId: String): Flow<List<TvEpgProgramEntity>> =
        epgDao.getProgramsForChannel(channelId, System.currentTimeMillis())

    fun getHistory(): Flow<List<HistoryEntity>> = historyDao.getRecentHistory()

    suspend fun getHistoryEntryOnce(url: String): HistoryEntity? = withContext(Dispatchers.IO) {
        historyDao.getByUrl(url)
    }
    fun getCustomStreams(): Flow<List<StreamEntity>> = streamDao.getAllStreams()

    suspend fun insertCustomStream(name: String, url: String) = withContext(Dispatchers.IO) {
        streamDao.insertStream(StreamEntity(name = name, streamUrl = url))
    }

    suspend fun deleteCustomStream(stream: StreamEntity) = withContext(Dispatchers.IO) {
        streamDao.deleteStream(stream)
    }

    suspend fun deleteCustomStreams(streams: List<StreamEntity>) = withContext(Dispatchers.IO) {
        streamDao.deleteStreams(streams)
    }

    suspend fun saveHistory(url: String, title: String, position: Long, duration: Long) =
        withContext(Dispatchers.IO) {
            historyDao.insertOrUpdate(
                HistoryEntity(
                    mediaUrl = url,
                    title = title,
                    lastPositionMs = position,
                    durationMs = duration
                )
            )
        }

    /** Replaces the IPTV channel list. Returns how many channels were loaded. */
    suspend fun loadM3u(inputStream: InputStream): Int = withContext(Dispatchers.IO) {
        val parsed = M3uParser.parse(inputStream)
        // A wrong link often returns an HTML page or an error text instead of a playlist.
        // Don't wipe the working channel list for that.
        if (parsed.isEmpty()) {
            throw java.io.IOException("No channels found at that link — is it an M3U playlist?")
        }
        channelDao.clearChannels()
        channelDao.insertChannels(parsed)
        parsed.size
    }

    suspend fun scanLocalVideos(): List<LocalVideoItem> = withContext(Dispatchers.IO) {
        videoScanner.scanDeviceVideos()
    }

    // ---- Local video groups & per-file metadata (played state, group membership) ----

    suspend fun clearPlaybackHistory() = withContext(Dispatchers.IO) { historyDao.deleteAll() }

    /** Forgets played flags and all user-made video groups (the files themselves are untouched). */
    suspend fun clearLocalVideoData() = withContext(Dispatchers.IO) {
        videoGroupDao.deleteAllMeta()
        videoGroupDao.deleteAllGroups()
    }

    fun getVideoGroups(): Flow<List<VideoGroupEntity>> = videoGroupDao.getAllGroups()
    fun getLocalVideoMeta(): Flow<List<LocalVideoMetaEntity>> = videoGroupDao.getAllMeta()

    suspend fun setVideoPlayed(filePath: String, isPlayed: Boolean) = withContext(Dispatchers.IO) {
        val existing = videoGroupDao.getMeta(filePath)
        if (existing != null) {
            videoGroupDao.setPlayed(filePath, isPlayed)
        } else {
            videoGroupDao.upsertMeta(LocalVideoMetaEntity(filePath = filePath, isPlayed = isPlayed))
        }
    }

    suspend fun setVideosPlayed(filePaths: List<String>, isPlayed: Boolean) = withContext(Dispatchers.IO) {
        filePaths.forEach { path ->
            val existing = videoGroupDao.getMeta(path)
            if (existing != null) videoGroupDao.setPlayed(path, isPlayed)
            else videoGroupDao.upsertMeta(LocalVideoMetaEntity(filePath = path, isPlayed = isPlayed))
        }
    }

    /** Creates a new named group containing exactly these files (VLC's "Add to video
     *  group" on a multi-selection, or the initial group a rename/ungroup acts on). */
    suspend fun createVideoGroup(name: String, filePaths: List<String>): Long = withContext(Dispatchers.IO) {
        val groupId = videoGroupDao.insertGroup(VideoGroupEntity(name = name))
        ensureMetaRowsExist(filePaths)
        videoGroupDao.assignGroup(filePaths, groupId)
        groupId
    }

    suspend fun addFilesToGroup(groupId: Long, filePaths: List<String>) = withContext(Dispatchers.IO) {
        ensureMetaRowsExist(filePaths)
        videoGroupDao.assignGroup(filePaths, groupId)
    }

    suspend fun renameVideoGroup(groupId: Long, name: String) = withContext(Dispatchers.IO) {
        videoGroupDao.renameGroup(groupId, name)
    }

    /** Dissolves the group: members go back to being standalone entries, the group
     *  itself is deleted. */
    suspend fun ungroupVideos(groupId: Long) = withContext(Dispatchers.IO) {
        videoGroupDao.clearGroupMembers(groupId)
        videoGroupDao.deleteGroup(groupId)
    }

    suspend fun removeFileFromGroup(filePath: String) = withContext(Dispatchers.IO) {
        videoGroupDao.assignGroup(listOf(filePath), null)
    }

    private suspend fun ensureMetaRowsExist(filePaths: List<String>) {
        filePaths.forEach { path ->
            if (videoGroupDao.getMeta(path) == null) {
                videoGroupDao.upsertMeta(LocalVideoMetaEntity(filePath = path))
            }
        }
    }

    suspend fun scanLocalAudio(): List<LocalAudioItem> = withContext(Dispatchers.IO) {
        audioScanner.scanDeviceAudio()
    }

    // ---- Playlist management (Playlists tab) ----

    fun getAllPlaylists(): Flow<List<PlaylistEntity>> = playlistDao.getAllPlaylists()

    fun getPlaylistItems(playlistId: Long): Flow<List<PlaylistItemEntity>> =
        playlistDao.getItemsForPlaylist(playlistId)

    fun getPlaylistItemCount(playlistId: Long): Flow<Int> = playlistDao.getItemCount(playlistId)

    suspend fun createPlaylist(name: String): Long = withContext(Dispatchers.IO) {
        playlistDao.insertPlaylist(PlaylistEntity(name = name))
    }

    suspend fun renamePlaylist(playlist: PlaylistEntity, newName: String) = withContext(Dispatchers.IO) {
        playlistDao.updatePlaylist(playlist.copy(name = newName))
    }

    suspend fun deletePlaylist(playlist: PlaylistEntity) = withContext(Dispatchers.IO) {
        playlistDao.clearPlaylist(playlist.id)
        playlistDao.deletePlaylist(playlist)
    }

    suspend fun addItemToPlaylist(playlistId: Long, title: String, url: String, group: String? = null, logo: String? = null) =
        withContext(Dispatchers.IO) {
            val existing = playlistDao.getItemsForPlaylistOnce(playlistId)
            playlistDao.insertItem(
                PlaylistItemEntity(
                    playlistId = playlistId,
                    title = title,
                    mediaUrl = url,
                    groupTitle = group,
                    logoUrl = logo,
                    position = existing.size
                )
            )
        }

    // ---- Bookmarks ----

    fun getBookmarksForMedia(mediaUrl: String): Flow<List<BookmarkEntity>> =
        bookmarkDao.getBookmarksForMedia(mediaUrl)

    suspend fun addBookmark(mediaUrl: String, mediaTitle: String, positionMs: Long, label: String) =
        withContext(Dispatchers.IO) {
            bookmarkDao.insertBookmark(
                BookmarkEntity(mediaUrl = mediaUrl, mediaTitle = mediaTitle, positionMs = positionMs, label = label)
            )
        }

    suspend fun deleteBookmark(bookmark: BookmarkEntity) = withContext(Dispatchers.IO) {
        bookmarkDao.deleteBookmark(bookmark)
    }

    /** Persists a channel's favorite flag directly (source of truth for Home's Favorite
     *  Channels row and the IPTV Channels tab's favorite filter — see
     *  TvPlayerViewModel.toggleFavorite). */
    suspend fun setChannelFavorite(channelId: String, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        channelDao.setFavorite(channelId, isFavorite)
    }

    suspend fun deleteChannel(channel: TvChannelEntity) = withContext(Dispatchers.IO) {
        channelDao.deleteChannel(channel)
    }

    /**
     * Toggles a playlist item's own favorite flag, and mirrors that onto a matching
     * entry in the "channels" table (matched by stream URL, since playlist items don't
     * carry a stable channelId) so the Home screen's Favorite Channels row and the
     * IPTV Channels tab both pick it up — favoriting a channel from either place ends
     * up meaning the same thing. If no channel with this stream URL exists yet (the
     * common case for an item added straight to a custom playlist rather than via the
     * IPTV import), one is created so there's something for "favorite" to attach to.
     */
    suspend fun setPlaylistItemFavorite(item: PlaylistItemEntity, isFavorite: Boolean) = withContext(Dispatchers.IO) {
        playlistDao.setItemFavorite(item.id, isFavorite)

        val existingChannel = channelDao.getChannelByStreamUrl(item.mediaUrl)
        if (existingChannel != null) {
            channelDao.setFavorite(existingChannel.channelId, isFavorite)
        } else if (isFavorite) {
            // Same channelId derivation M3uParser uses for entries with no tvg-id, so a
            // later real M3U import of the same channel will land on the same row
            // instead of creating a duplicate.
            val channelId = item.title.lowercase().replace(" ", "_")
            channelDao.insertChannel(
                TvChannelEntity(
                    channelId = channelId,
                    name = item.title,
                    logoUrl = item.logoUrl,
                    groupTitle = item.groupTitle ?: "General",
                    streamUrl = item.mediaUrl,
                    isFavorite = true
                )
            )
        }
    }

    suspend fun removeItemFromPlaylist(item: PlaylistItemEntity) = withContext(Dispatchers.IO) {
        playlistDao.deleteItem(item)
    }

    suspend fun removeItemsFromPlaylist(items: List<PlaylistItemEntity>) = withContext(Dispatchers.IO) {
        playlistDao.deleteItems(items)
    }

    /** Moves items (typically a multi-selected batch) into a different playlist. */
    suspend fun moveItemsToPlaylist(items: List<PlaylistItemEntity>, targetPlaylistId: Long) =
        withContext(Dispatchers.IO) {
            val startIndex = playlistDao.getItemsForPlaylistOnce(targetPlaylistId).size
            val moved = items.mapIndexed { index, item ->
                item.copy(id = 0, playlistId = targetPlaylistId, position = startIndex + index)
            }
            playlistDao.deleteItems(items)
            playlistDao.insertItems(moved)
        }

    /** Persists a full reorder (e.g. after drag / move up-down) in one shot. */
    suspend fun reorderPlaylistItems(items: List<PlaylistItemEntity>) = withContext(Dispatchers.IO) {
        val reindexed = items.mapIndexed { index, item -> item.copy(position = index) }
        playlistDao.updateItems(reindexed)
    }

    /** Imports an M3U file directly into a specific user playlist (as opposed to the global channel list). */
    suspend fun importM3uIntoPlaylist(playlistId: Long, inputStream: InputStream) = withContext(Dispatchers.IO) {
        val entries: List<M3uEntry> = M3uParser.parseEntries(inputStream)
        val existingCount = playlistDao.getItemsForPlaylistOnce(playlistId).size
        val items = entries.mapIndexed { index, entry ->
            PlaylistItemEntity(
                playlistId = playlistId,
                title = entry.name,
                mediaUrl = entry.streamUrl,
                logoUrl = entry.logoUrl,
                groupTitle = entry.groupTitle,
                position = existingCount + index
            )
        }
        playlistDao.insertItems(items)
    }

    suspend fun getPlaylistItemsOnce(playlistId: Long): List<PlaylistItemEntity> = withContext(Dispatchers.IO) {
        playlistDao.getItemsForPlaylistOnce(playlistId)
    }

    suspend fun getAllPlaylistsOnce(): List<PlaylistEntity> = withContext(Dispatchers.IO) {
        playlistDao.getAllPlaylistsOnce()
    }

    suspend fun getAllStreamsOnce(): List<StreamEntity> = withContext(Dispatchers.IO) {
        streamDao.getAllStreamsOnce()
    }

    /** Used by settings-import restore: re-creates playlists (with fresh ids) from a backup. */
    suspend fun restorePlaylist(name: String, items: List<PlaylistItemEntity>) = withContext(Dispatchers.IO) {
        val newId = playlistDao.insertPlaylist(PlaylistEntity(name = name))
        playlistDao.insertItems(items.mapIndexed { index, item -> item.copy(id = 0, playlistId = newId, position = index) })
    }

    suspend fun restoreCustomStream(stream: StreamEntity) = withContext(Dispatchers.IO) {
        streamDao.insertStream(stream.copy(id = 0))
    }
}
