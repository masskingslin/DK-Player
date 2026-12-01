package com.dk.tvplayer.util

import android.content.Context
import android.net.Uri
import java.io.File
import java.util.Locale

/**
 * Re-times an external .srt / .vtt file by writing a shifted copy into the cache — the basis of
 * the "Subtitle sync" +/- 0.1 s buttons (Media3 has no built-in subtitle offset).
 * Only local files are shifted; remote subtitle URLs and ASS/SSA files are left alone.
 */
object SubtitleShifter {
    private val TIME = Regex("""(?:(\d{1,2}):)?(\d{1,2}):(\d{2})[,.](\d{3})""")

    /** @return the shifted copy's Uri, or null if [source] can't be shifted. */
    fun shift(context: Context, source: String, offsetMs: Long): Uri? {
        return runCatching {
            val file = when {
                source.startsWith("file:") -> File(Uri.parse(source).path ?: return null)
                source.startsWith("/") -> File(source)
                else -> return null
            }
            val ext = file.extension.lowercase()
            if (ext != "srt" && ext != "vtt") return null

            val shifted = file.readText(Charsets.UTF_8).lines().joinToString("\n") { line ->
                if ("-->" in line) shiftLine(line, offsetMs, ext == "srt") else line
            }
            val dir = File(context.cacheDir, "subs").apply { mkdirs() }
            val out = File(dir, "shift_${file.absolutePath.hashCode()}_$offsetMs.$ext")
            out.writeText(shifted, Charsets.UTF_8)
            Uri.fromFile(out)
        }.getOrNull()
    }

    private fun shiftLine(line: String, offsetMs: Long, alwaysHours: Boolean): String {
        return TIME.replace(line) { m ->
            val hasHours = m.groupValues[1].isNotEmpty()
            val h = m.groupValues[1].ifEmpty { "0" }.toLong()
            val min = m.groupValues[2].toLong()
            val sec = m.groupValues[3].toLong()
            val ms = m.groupValues[4].toLong()
            val total = (((h * 60 + min) * 60 + sec) * 1000 + ms + offsetMs).coerceAtLeast(0L)
            val sep = if (m.value.contains(',')) ',' else '.'
            val th = total / 3_600_000
            val tm = (total / 60_000) % 60
            val ts = (total / 1000) % 60
            val tms = total % 1000
            if (alwaysHours || hasHours || th > 0) {
                String.format(Locale.US, "%02d:%02d:%02d%c%03d", th, tm, ts, sep, tms)
            } else {
                String.format(Locale.US, "%02d:%02d%c%03d", tm, ts, sep, tms)
            }
        }
    }
}
