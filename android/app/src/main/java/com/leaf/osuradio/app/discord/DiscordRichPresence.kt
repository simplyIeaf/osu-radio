package com.leaf.osuradio.discord

import android.content.Context
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.leaf.osuradio.BuildConfig
import com.leaf.osuradio.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.random.Random

data class PresenceTrack(
    val title: String,
    val artist: String,
    val startMs: Long,
    val endMs: Long?,
    val folder: File
)

class DiscordRichPresence(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val artwork = DiscordArtwork(client)

    private var socket: WebSocket? = null
    private var ready = false
    private var acknowledged = true
    private var sequence: Long? = null
    private var track: PresenceTrack? = null
    private var sentTrack: PresenceTrack? = null
    private var lastSentAt = 0L
    private var attempts = 0
    private var heartbeatJob: Job? = null
    private var sendJob: Job? = null
    private var idleJob: Job? = null
    private var reconnectJob: Job? = null

    fun update(next: PresenceTrack?) {
        if (!DiscordTokenStore.connected.value) {
            shutdown()
            return
        }
        track = next
        if (next == null) {
            if (ready) scheduleSend()
            if (idleJob?.isActive != true) {
                idleJob = scope.launch {
                    delay(30_000L)
                    Logger.discord("Disconnecting: nothing has played for 30 seconds")
                    disconnect()
                }
            }
            return
        }
        idleJob?.cancel()
        if (socket == null) {
            if (reconnectJob?.isActive != true) connect()
        } else if (ready) {
            scheduleSend()
        }
    }

    fun shutdown() {
        if (socket != null) Logger.discord("Disconnecting: logged out or music service stopped")
        track = null
        idleJob?.cancel()
        disconnect()
    }

    private fun connect() {
        Logger.discord("Connecting to the gateway")
        val request = Request.Builder()
            .url("wss://gateway.discord.gg/?v=10&encoding=json")
            .build()
        socket = client.newWebSocket(request, listener)
    }

    private fun disconnect() {
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        sendJob?.cancel()
        val current = socket
        if (current != null && ready) current.send(presencePayload(null, null))
        current?.close(1000, null)
        socket = null
        ready = false
        sentTrack = null
        sequence = null
        attempts = 0
    }

    private fun reconnect() {
        heartbeatJob?.cancel()
        sendJob?.cancel()
        socket?.cancel()
        socket = null
        ready = false
        sentTrack = null
        sequence = null
        if (track == null) return
        val wait = (2_000L shl attempts.coerceAtMost(6)).coerceAtMost(120_000L)
        attempts++
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(wait)
            if (track != null && DiscordTokenStore.load(appContext) != null) connect()
        }
    }

    private val listener = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = runCatching { JsonParser.parseString(text).asJsonObject }.getOrNull() ?: return
            scope.launch {
                if (webSocket === socket) handle(webSocket, message)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            scope.launch {
                if (webSocket !== socket) return@launch
                Logger.discord("Gateway closed with code $code $reason")
                if (code == 4004) {
                    disconnect()
                    DiscordTokenStore.clear(appContext)
                } else {
                    reconnect()
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            scope.launch {
                if (webSocket !== socket) return@launch
                Logger.discord("Connection failed: ${t.javaClass.simpleName}: ${t.message}")
                reconnect()
            }
        }
    }

    private fun handle(webSocket: WebSocket, message: JsonObject) {
        message["s"]?.takeIf { !it.isJsonNull }?.let { sequence = it.asLong }
        when (message["op"]?.asInt) {
            0 -> if (message["t"]?.asString == "READY") {
                ready = true
                Logger.discord("Connected")
                attempts = 0
                lastSentAt = 0L
                scheduleSend()
            }
            1 -> sendHeartbeat(webSocket)
            7, 9 -> {
                Logger.discord("Discord asked to reconnect, op ${message["op"].asInt}")
                reconnect()
            }
            10 -> {
                startHeartbeat(webSocket, message["d"].asJsonObject["heartbeat_interval"].asLong)
                identify(webSocket)
            }
            11 -> acknowledged = true
        }
    }

    private fun identify(webSocket: WebSocket) {
        val token = DiscordTokenStore.load(appContext) ?: return
        val properties = JsonObject().apply {
            addProperty("os", "Android")
            addProperty("browser", "osu!radio")
            addProperty("device", "osu!radio")
        }
        val data = JsonObject().apply {
            addProperty("token", token)
            add("properties", properties)
        }
        webSocket.send(payload(2, data))
    }

    private fun startHeartbeat(webSocket: WebSocket, interval: Long) {
        heartbeatJob?.cancel()
        acknowledged = true
        heartbeatJob = scope.launch {
            delay((interval * Random.nextDouble()).toLong())
            while (isActive) {
                if (!acknowledged) {
                    Logger.discord("Reconnecting: Discord stopped answering heartbeats")
                    reconnect()
                    break
                }
                acknowledged = false
                sendHeartbeat(webSocket)
                delay(interval)
            }
        }
    }

    private fun sendHeartbeat(webSocket: WebSocket) {
        val value = sequence
        webSocket.send("""{"op":1,"d":${value ?: "null"}}""")
    }

    private fun scheduleSend() {
        if (sendJob?.isActive == true) return
        sendJob = scope.launch {
            delay(maxOf(1_000L, lastSentAt + 4_000L - System.currentTimeMillis()))
            while (true) {
                val next = track
                if (isSame(next, sentTrack) && lastSentAt != 0L) break
                val token = DiscordTokenStore.load(appContext) ?: break
                val image = next?.let { artwork.resolve(token, it.folder) }
                if (next !== track) continue
                if (socket?.send(presencePayload(next, image)) != true) break
                sentTrack = next
                lastSentAt = System.currentTimeMillis()
                delay(4_000L)
            }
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

    private fun presencePayload(next: PresenceTrack?, image: String?): String {
        val activities = JsonArray()
        if (next != null) {
            val activity = JsonObject().apply {
                addProperty("name", "osu!radio")
                addProperty("type", 2)
                addProperty("details", fit(next.title))
                addProperty("state", fit(next.artist))
                add("timestamps", JsonObject().apply {
                    addProperty("start", next.startMs)
                    next.endMs?.let { addProperty("end", it) }
                })
                if (BuildConfig.DISCORD_APP_ID.isNotBlank()) {
                    addProperty("application_id", BuildConfig.DISCORD_APP_ID)
                }
                if (image != null) {
                    add("assets", JsonObject().apply {
                        addProperty("large_image", image)
                        addProperty("large_text", fit(next.title))
                    })
                }
            }
            activities.add(activity)
        }
        val data = JsonObject().apply {
            add("since", JsonNull.INSTANCE)
            add("activities", activities)
            addProperty("status", "online")
            addProperty("afk", true)
        }
        return payload(3, data)
    }

    private fun payload(op: Int, data: JsonObject): String = JsonObject().apply {
        addProperty("op", op)
        add("d", data)
    }.toString()

    private fun fit(value: String): String = value.take(128).padEnd(2, '\u200B')

    companion object {
        private const val TAG = "DiscordRichPresence"
    }
}
