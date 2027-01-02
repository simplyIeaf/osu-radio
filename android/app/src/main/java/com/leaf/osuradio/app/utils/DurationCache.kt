package com.leaf.osuradio.utils

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

object DurationCache {
    private const val TAG = "DurationCache"
    private const val FILE_NAME = "durations.json"

    private data class Entry(val size: Long = 0L, val modified: Long = 0L, val duration: Long = 0L)

    private val gson = Gson()
    private var entries: MutableMap<String, Entry>? = null
    private var dirty = false

    @Synchronized
    fun get(context: Context, file: File, read: (File) -> Long): Long {
        val map = entries ?: load(context).also { entries = it }
        val size = file.length()
        val modified = file.lastModified()
        val cached = map[file.absolutePath]
        if (cached != null && cached.size == size && cached.modified == modified) return cached.duration
        val duration = read(file)
        if (duration > 0L) {
            map[file.absolutePath] = Entry(size, modified, duration)
            dirty = true
        }
        return duration
    }

    @Synchronized
    fun save(context: Context) {
        val map = entries ?: return
        if (!dirty) return
        try {
            val temp = File(context.filesDir, "$FILE_NAME.tmp")
            temp.writeText(gson.toJson(map))
            if (temp.renameTo(File(context.filesDir, FILE_NAME))) dirty = false
        } catch (e: Exception) {
            Logger.error(TAG, "Failed to save durations", e)
        }
    }

    private fun load(context: Context): MutableMap<String, Entry> = try {
        val file = File(context.filesDir, FILE_NAME)
        val type = object : TypeToken<MutableMap<String, Entry>>() {}.type
        if (file.exists()) gson.fromJson<MutableMap<String, Entry>>(file.readText(), type) ?: mutableMapOf()
        else mutableMapOf()
    } catch (e: Exception) {
        Logger.error(TAG, "Failed to load durations", e)
        mutableMapOf()
    }
}
