package com.leaf.osuradio.discord

import android.content.Context
import com.leaf.osuradio.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs

data class PresenceTrack(
    val title: String,
    val artist: String,
    val startMs: Long,
    val endMs: Long?,
    val durationMs: Long,
    val folder: File
)

class DiscordRichPresence(context: Context, private val scope: CoroutineScope) {
    private var enabled = false
    private var created = false
    private var track: PresenceTrack? = null
    private var sentTrack: PresenceTrack? = null
    private var lookupJob: Job? = null
    private var retryJob: Job? = null
    private var pumpJob: Job? = null

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) {
            clearPresence()
        } else if (track != null) {
            sendCurrent()
        }
    }

    fun update(next: PresenceTrack?) {
        track = next
        if (!enabled) return
        if (next == null) {
            clearPresence()
            return
        }
        if (isSame(next, sentTrack)) return
        sendCurrent()
    }

    fun shutdown() {
        clearPresence()
        pumpJob?.cancel()
        if (created) {
            NativeDiscord.destroy()
            created = false
        }
    }

    private fun sendCurrent() {
        val next = track ?: return
        if (!createIfNeeded()) return
        lookupJob?.cancel()
        retryJob?.cancel()
        lookupJob = scope.launch {
            val image = DiscordArtwork.resolve(next.folder, next.durationMs)
            if (next !== track || !enabled) return@launch
            NativeDiscord.update(
                "osu!radio".toByteArray(),
                fit(next.title).toByteArray(),
                fit(next.artist).toByteArray(),
                next.startMs,
                next.endMs ?: 0L,
                image?.let { shorten(it).toByteArray() }
            )
            sentTrack = next
        }
    }

    private fun createIfNeeded(): Boolean {
        if (!DiscordSocialSdk.isAvailable) return false
        val id = BuildConfig.DISCORD_APP_ID.toLongOrNull() ?: return false
        if (!created) {
            NativeDiscord.create(id)
            created = true
        }
        startPump()
        return true
    }

    private fun startPump() {
        if (pumpJob?.isActive == true) return
        pumpJob = scope.launch {
            while (isActive) {
                if (NativeDiscord.runCallbacks() == NativeDiscord.FAILED) scheduleRetry()
                delay(if (enabled && track != null) 250L else 1_000L)
            }
        }
    }

    private fun scheduleRetry() {
        sentTrack = null
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(10_000L)
            if (enabled) sendCurrent()
        }
    }

    private fun clearPresence() {
        lookupJob?.cancel()
        retryJob?.cancel()
        sentTrack = null
        if (created) {
            NativeDiscord.clear()
            NativeDiscord.runCallbacks()
        }
    }

    private fun isSame(first: PresenceTrack?, second: PresenceTrack?): Boolean {
        if (first == null || second == null) return first == second
        return first.folder == second.folder &&
            first.title == second.title &&
            first.artist == second.artist &&
            abs(first.startMs - second.startMs) < 2_000L &&
            abs((first.endMs ?: 0L) - (second.endMs ?: 0L)) < 2_000L
    }

    private fun shorten(url: String): String =
        if (url.length > 300) url.substringBefore("&default=") else url

    private fun fit(value: String): String = value.take(128).padEnd(2, '\u200B')
}
