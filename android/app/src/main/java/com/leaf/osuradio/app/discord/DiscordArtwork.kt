package com.leaf.osuradio.discord

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.leaf.osuradio.BuildConfig
import com.leaf.osuradio.network.NerinyanApi
import com.leaf.osuradio.utils.Logger
import com.leaf.osuradio.utils.OszImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class DiscordArtwork(private val client: OkHttpClient) {
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun resolve(token: String, folder: File): String? {
        val applicationId = BuildConfig.DISCORD_APP_ID
        if (applicationId.isBlank()) return null
        cache[folder.absolutePath]?.let { return it }
        return withContext(Dispatchers.IO) {
            try {
                val setId = beatmapSetId(folder)
                if (setId == null) {
                    Logger.error("DiscordArtwork", "No beatmapset ID found for ${folder.name}")
                    return@withContext null
                }
                val body = JsonObject().apply {
                    add("urls", JsonArray().apply {
                        add("https://assets.ppy.sh/beatmaps/$setId/covers/list@2x.jpg")
                    })
                }
                val request = Request.Builder()
                    .url("https://discord.com/api/v10/applications/$applicationId/external-assets")
                    .header("Authorization", token)
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Logger.error("DiscordArtwork", "external-assets returned ${response.code}: ${response.body?.string().orEmpty().take(200)}")
                        return@use null
                    }
                    val path = JsonParser.parseString(response.body?.string().orEmpty())
                        .asJsonArray[0].asJsonObject["external_asset_path"].asString
                    "mp:$path".also { cache[folder.absolutePath] = it }
                }
            } catch (e: Exception) {
                Logger.error("DiscordArtwork", "Could not resolve artwork for ${folder.name}", e)
                null
            }
        }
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

    companion object {
        const val MARKER = ".beatmapsetid"
    }
}
