package com.dk.tvplayer.util

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The last few stream / playlist links the user added, so re-adding an IPTV source is one tap.
 * Stored in private app preferences. Note that a provider link can contain the account
 * username and password — the dialog therefore only ever *shows* the host, never the full URL.
 */
object RecentStreams {
    data class Entry(val name: String, val url: String, val isPlaylist: Boolean)

    private const val PREFS = "dk_recent_streams"
    private const val KEY = "items"
    private const val MAX = 8

    fun load(context: Context): List<Entry> = runCatching {
        val array = JSONArray(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        )
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Entry(o.optString("name"), o.getString("url"), o.optBoolean("playlist", false))
        }
    }.getOrDefault(emptyList())

    fun add(context: Context, entry: Entry) {
        val updated = (listOf(entry) + load(context).filter { it.url != entry.url }).take(MAX)
        save(context, updated)
    }

    fun remove(context: Context, url: String) {
        save(context, load(context).filter { it.url != url })
    }

    private fun save(context: Context, items: List<Entry>) {
        val array = JSONArray()
        items.forEach {
            array.put(
                JSONObject().put("name", it.name).put("url", it.url).put("playlist", it.isPlaylist)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }
}
