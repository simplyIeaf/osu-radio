package com.leaf.osuradio.discord

import android.content.Context
import com.leaf.osuradio.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import night.milkyway.antisocialcord.DiscordRpcClient
import night.milkyway.antisocialcord.api.AbstractRpcEventHandler
import night.milkyway.antisocialcord.model.Activity
import night.milkyway.antisocialcord.model.ActivityAssets
import night.milkyway.antisocialcord.model.ActivityButton
import night.milkyway.antisocialcord.model.ActivityTimestamps
import night.milkyway.antisocialcord.model.ActivityType
import night.milkyway.antisocialcord.model.RpcPayload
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
    private val client = DiscordRpcClient(context.applicationContext)

    @Volatile private var enabled = false
    @Volatile private var ready = false
    @Volatile private var connecting = false
    private var track: PresenceTrack? = null
    private var sentTrack: PresenceTrack? = null
    private var lookupJob: Job? = null
    private var timeoutJob: Job? = null
    private var reconnectJob: Job? = null

    init {
        client.addListener(object : AbstractRpcEventHandler() {
            override fun onReady(payload: RpcPayload) {
                scope.launch {
                    ready = true
                    connecting = false
                    timeoutJob?.cancel()
                    sendCurrent()
                }
            }

            override fun onDisconnected(code: Int?) {
                scope.launch {
                    ready = false
                    connecting = false
                    sentTrack = null
                    if (enabled && track != null) scheduleReconnect()
                }
            }
        })
    }

    fun setEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) {
            disconnect()
        } else if (track != null) {
            connectIfNeeded()
        }
    }

    fun update(next: PresenceTrack?) {
        track = next
        if (!enabled) return
        if (next == null) {
            reconnectJob?.cancel()
            lookupJob?.cancel()
            if (ready) {
                client.clearActivity()
            }
            sentTrack = null
            return
        }
        if (isSame(next, sentTrack)) return
        if (!ready) {
            connectIfNeeded()
            return
        }
        sendCurrent()
    }

    fun shutdown() {
        disconnect()
    }

    private fun sendCurrent() {
        val next = track ?: return
        lookupJob?.cancel()
        lookupJob = scope.launch {
            val image = DiscordArtwork.resolve(next.folder, next.durationMs)
            if (next !== track || !ready) return@launch
            val activity = Activity(
                name = "osu!radio",
                activityType = ActivityType.LISTENING,
                details = fit(next.title),
                state = fit(next.artist),
                timestamps = ActivityTimestamps(start = next.startMs, end = next.endMs),
                assets = image?.let { ActivityAssets(largeImage = it) },
                buttons = listOf(ActivityButton("GitHub", "https://github.com/simplyIeaf/osu-radio"))
            )
            client.setActivity(activity)
            sentTrack = next
        }
    }

    private fun connectIfNeeded() {
        if (ready || connecting) return
        if (!client.isDiscordInstalled()) {
            return
        }
        val id = BuildConfig.DISCORD_APP_ID.toLongOrNull()
        if (id == null) {
            return
        }
        connecting = true
        try {
            client.connect(id)
        } catch (_: Exception) {
            connecting = false
            return
        }
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(15_000L)
            if (!ready) {
                connecting = false
            }
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(10_000L)
            if (enabled && track != null && !ready) connectIfNeeded()
        }
    }

    private fun disconnect() {
        timeoutJob?.cancel()
        reconnectJob?.cancel()
        lookupJob?.cancel()
        track = null
        sentTrack = null
        client.disconnect()
        ready = false
        connecting = false
    }

    private fun isSame(first: PresenceTrack?, second: PresenceTrack?): Boolean {
        if (first == null || second == null) return first == second
        return first.folder == second.folder &&
            first.title == second.title &&
            first.artist == second.artist &&
            abs(first.startMs - second.startMs) < 2_000L &&
            abs((first.endMs ?: 0L) - (second.endMs ?: 0L)) < 2_000L
    }

    private fun fit(value: String): String = value.take(128).padEnd(2, '\u200B')
}
