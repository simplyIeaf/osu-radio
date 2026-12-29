package com.leaf.osuradio.discord

import com.leaf.osuradio.network.NerinyanApi
import com.leaf.osuradio.utils.OszImporter
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object DiscordArtwork {
    const val MARKER = ".beatmapsetid"

    private val cache = ConcurrentHashMap<String, String>()
    private val lastFailure = ConcurrentHashMap<String, Long>()
    private const val RETRY_BACKOFF_MS = 60_000L

    suspend fun resolve(folder: File): String? {
        cache[folder.absolutePath]?.let { return it }
        lastFailure[folder.absolutePath]?.let { last ->
            if (System.currentTimeMillis() - last < RETRY_BACKOFF_MS) return null
        }
        val setId = beatmapSetId(folder)
        if (setId == null) {
            lastFailure[folder.absolutePath] = System.currentTimeMillis()
            return null
        }
        val url = "https://assets.ppy.sh/beatmaps/$setId/covers/list@2x.jpg"
        cache[folder.absolutePath] = url
        return url
    }

    private suspend fun beatmapSetId(folder: File): Long? {
        val marker = File(folder, MARKER)
        if (marker.exists()) marker.readText().trim().toLongOrNull()?.let { return it }
        Regex("^(\\d+)\\s").find(folder.name)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        val parts = folder.name.split(" - ", limit = 2)
        val match = NerinyanApi.search(
            query = parts.joinToString(" "),
            page = 0,
            pageSize = 20,
            sort = NerinyanApi.SortOption.DEFAULT,
            status = NerinyanApi.StatusOption.ALL
        ).firstOrNull {
            OszImporter.sanitizeFolderName("${it.artist} - ${it.title}").equals(folder.name, ignoreCase = true)
        } ?: return null
        runCatching { marker.writeText(match.id.toString()) }
        return match.id
    }
}
