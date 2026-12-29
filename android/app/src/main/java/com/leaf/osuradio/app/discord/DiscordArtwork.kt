package com.leaf.osuradio.discord

import com.leaf.osuradio.data.NerinyanBeatmapSet
import com.leaf.osuradio.network.NerinyanApi
import com.leaf.osuradio.utils.OszImporter
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object DiscordArtwork {
    const val MARKER = ".osusetid"
    private const val GUESS_MARKER = ".beatmapsetid"
    private const val RETRY_BACKOFF_MS = 60_000L
    private const val LENGTH_TOLERANCE_MS = 10_000L

    private val cache = ConcurrentHashMap<String, String>()
    private val lastFailure = ConcurrentHashMap<String, Long>()
    private val setIdLine = Regex("(?m)^BeatmapSetID\\s*:\\s*(\\d+)")
    private val leadingId = Regex("^(\\d{4,})\\s+")

    fun setIdFrom(beatmap: String): Long? =
        setIdLine.find(beatmap)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0L }

    fun remember(folder: File, setId: Long?) {
        if (setId == null) return
        runCatching { File(folder, MARKER).writeText(setId.toString()) }
        cache.remove(folder.absolutePath)
        lastFailure.remove(folder.absolutePath)
    }

    suspend fun resolve(folder: File, durationMs: Long): String? {
        val key = folder.absolutePath
        cache[key]?.let { return it }
        lastFailure[key]?.let { if (System.currentTimeMillis() - it < RETRY_BACKOFF_MS) return null }

        val known = readId(File(folder, MARKER))
            ?: leadingId.find(folder.name)?.groupValues?.get(1)?.toLongOrNull()
        val guess = readId(File(folder, GUESS_MARKER))
        val matches = search(folder.name.replace(leadingId, ""))
        val set = if (known != null) matches.firstOrNull { it.id == known } else pick(matches, guess, durationMs)
        val id = known ?: set?.id ?: guess
        if (id == null) {
            lastFailure[key] = System.currentTimeMillis()
            return null
        }
        val url = coverUrl(id, set)
        if (set != null && (known != null || durationMs > 0L)) cache[key] = url
        return url
    }

    private fun readId(file: File): Long? =
        runCatching { file.readText().trim().toLong() }.getOrNull()

    private suspend fun search(name: String): List<NerinyanBeatmapSet> =
        NerinyanApi.search(
            query = name.split(" - ", limit = 2).joinToString(" "),
            page = 0,
            pageSize = 50,
            sort = NerinyanApi.SortOption.DEFAULT,
            status = NerinyanApi.StatusOption.ALL
        ).filter {
            OszImporter.sanitizeFolderName("${it.artist} - ${it.title}").equals(name, ignoreCase = true)
        }

    private fun pick(matches: List<NerinyanBeatmapSet>, guess: Long?, durationMs: Long): NerinyanBeatmapSet? {
        if (matches.isEmpty()) return null
        if (durationMs <= 0L) return matches.firstOrNull { it.id == guess } ?: matches.first()
        fun gap(set: NerinyanBeatmapSet): Long =
            set.beatmaps.minOfOrNull { abs(it.total_length * 1000L - durationMs) } ?: Long.MAX_VALUE / 2
        val best = matches.minOf { gap(it) }
        val close = matches.filter { gap(it) - best <= LENGTH_TOLERANCE_MS }
        return close.firstOrNull { it.id == guess } ?: close.maxByOrNull { it.play_count }
    }

    private fun coverUrl(id: Long, set: NerinyanBeatmapSet?): String {
        val covers = "https://assets.ppy.sh/beatmaps/$id/covers"
        val updated = set?.last_updated.orEmpty().filter { it.isDigit() }
        val version = if (updated.isEmpty()) "" else "?$updated"
        return "https://wsrv.nl/?url=" + encode("$covers/fullsize.jpg$version") +
            "&w=512&h=512&fit=cover&a=center&output=jpg&default=" + encode("$covers/list@2x.jpg")
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")
}
