package com.osuradio.app.discord

import com.google.gson.JsonObject
import com.osuradio.app.BuildConfig
import com.osuradio.app.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SocketChannel
import java.util.UUID
import kotlin.math.abs

data class PresenceTrack(
    val title: String,
    val artist: String,
    val startMs: Long,
    val endMs: Long?,
    val folder: File
)

class DiscordRichPresence(
    private val scope: CoroutineScope,
    private val enabled: () -> Boolean,
    private val current: () -> PresenceTrack?
) {
    @Volatile
    private var channel: SocketChannel? = null
    private var job: Job? = null
    private var sent: PresenceTrack? = null
    private var sentAt = 0L

    fun start() {
        if (job != null) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                var wait = POLL_MS
                try {
                    tick()
                } catch (e: IOException) {
                    Logger.warn(TAG, "Discord connection lost: ${e.message}")
                    close()
                    wait = RETRY_MS
                } catch (e: Exception) {
                    Logger.warn(TAG, "Rich presence update failed: ${e.message}")
                    close()
                    wait = RETRY_MS
                }
                delay(wait)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        close()
    }

    private suspend fun tick() {
        if (!enabled() || BuildConfig.DISCORD_APP_ID.isBlank()) {
            close()
            return
        }
        val track = current()
        if (channel == null) {
            if (track == null) return
            connect()
        }
        val now = System.currentTimeMillis()
        if (sentAt != 0L && isSame(track, sent) && now - sentAt < REFRESH_MS) return
        val image = track?.let { BeatmapArt.resolve(it.folder) }
        if (track != null && image == null) Logger.warn(TAG, "No cover art found for ${track.folder.name}")
        send(OP_FRAME, activity(track, image))
        val (_, reply) = read()
        if (ERROR_EVENT.containsMatchIn(reply)) Logger.warn(TAG, "Discord rejected the activity: $reply")
        sent = track
        sentAt = now
    }

    private fun connect() {
        for (path in socketPaths()) {
            if (!path.exists()) continue
            val candidate = SocketChannel.open(StandardProtocolFamily.UNIX)
            try {
                candidate.connect(UnixDomainSocketAddress.of(path.toPath()))
                channel = candidate
                send(OP_HANDSHAKE, JsonObject().apply {
                    addProperty("v", 1)
                    addProperty("client_id", BuildConfig.DISCORD_APP_ID)
                })
                val (op, body) = read()
                if (op != OP_FRAME) throw IOException("Handshake rejected: $body")
                return
            } catch (e: IOException) {
                Logger.warn(TAG, "Could not use ${path.path}: ${e.message}")
                channel = null
                runCatching { candidate.close() }
            }
        }
        throw IOException("Discord is not running")
    }

    private fun socketPaths(): List<File> {
        val roots = listOfNotNull(
            System.getenv("XDG_RUNTIME_DIR"),
            System.getenv("TMPDIR"),
            "/tmp"
        ).distinct()
        val folders = listOf(
            "",
            "app/com.discordapp.Discord",
            "app/com.discordapp.DiscordCanary",
            "app/dev.vencord.Vesktop",
            ".flatpak/dev.vencord.Vesktop/xdg-run",
            "snap.discord",
            "snap.discord-canary"
        )
        return roots.flatMap { root ->
            folders.flatMap { folder ->
                (0..9).map { File(File(root, folder), "discord-ipc-$it") }
            }
        }
    }

    private fun activity(track: PresenceTrack?, image: String?): JsonObject {
        val args = JsonObject().apply { addProperty("pid", ProcessHandle.current().pid()) }
        if (track != null) {
            args.add("activity", JsonObject().apply {
                addProperty("type", 2)
                addProperty("details", fit(track.title))
                addProperty("state", fit(track.artist))
                add("timestamps", JsonObject().apply {
                    addProperty("start", track.startMs)
                    track.endMs?.let { addProperty("end", it) }
                })
                if (image != null) {
                    add("assets", JsonObject().apply {
                        addProperty("large_image", image)
                        addProperty("large_text", fit(track.title))
                    })
                }
            })
        }
        return JsonObject().apply {
            addProperty("cmd", "SET_ACTIVITY")
            add("args", args)
            addProperty("nonce", UUID.randomUUID().toString())
        }
    }

    private fun send(op: Int, data: JsonObject) {
        val target = channel ?: throw IOException("Not connected")
        val body = data.toString().toByteArray(Charsets.UTF_8)
        val buffer = ByteBuffer.allocate(8 + body.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(op).putInt(body.size).put(body).flip()
        while (buffer.hasRemaining()) target.write(buffer)
    }

    private fun read(): Pair<Int, String> {
        val header = readExactly(8)
        val op = header.int
        val length = header.int
        if (length < 0 || length > MAX_FRAME) throw IOException("Invalid frame")
        val body = String(readExactly(length).array(), Charsets.UTF_8)
        if (op == OP_CLOSE) throw IOException("Discord closed the connection: $body")
        return op to body
    }

    private fun readExactly(size: Int): ByteBuffer {
        val source = channel ?: throw IOException("Not connected")
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        while (buffer.hasRemaining()) {
            if (source.read(buffer) < 0) throw IOException("Connection closed")
        }
        buffer.flip()
        return buffer
    }

    private fun close() {
        runCatching { channel?.close() }
        channel = null
        sent = null
        sentAt = 0L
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

    private companion object {
        const val TAG = "DiscordRichPresence"
        val ERROR_EVENT = Regex("\"evt\"\\s*:\\s*\"ERROR\"")
        const val OP_HANDSHAKE = 0
        const val OP_FRAME = 1
        const val OP_CLOSE = 2
        const val MAX_FRAME = 1_048_576
        const val POLL_MS = 4_000L
        const val RETRY_MS = 15_000L
        const val REFRESH_MS = 60_000L
    }
}
