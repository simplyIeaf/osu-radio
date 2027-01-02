package com.osuradio.app.audio

import com.osuradio.app.utils.Logger
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

object FfmpegStretcher {
    private const val TAG = "FfmpegStretcher"
    private const val CHUNK_FLOATS = 16 * 1024

    fun process(
        samples: FloatArray,
        channels: Int,
        sampleRate: Float,
        tempo: Float,
        pitch: Float,
        ffmpeg: String = AudioConverter.ffmpegPath()
    ): FloatArray? {
        var process: Process? = null
        return try {
            val rate = sampleRate.toInt().toString()
            val count = channels.toString()
            val filter = String.format(
                Locale.US,
                "rubberband=tempo=%.4f:pitch=%.4f:pitchq=quality:channels=together:transients=smooth",
                tempo,
                pitch
            )
            val running = ProcessBuilder(
                ffmpeg, "-loglevel", "error",
                "-f", "f32le", "-ar", rate, "-ac", count, "-i", "pipe:0",
                "-af", filter,
                "-f", "f32le", "-ar", rate, "-ac", count, "pipe:1"
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            process = running
            val writer = thread(isDaemon = true) {
                runCatching {
                    running.outputStream.use { output ->
                        val buffer = ByteBuffer.allocate(CHUNK_FLOATS * 4).order(ByteOrder.LITTLE_ENDIAN)
                        var offset = 0
                        while (offset < samples.size) {
                            val length = minOf(CHUNK_FLOATS, samples.size - offset)
                            buffer.asFloatBuffer().put(samples, offset, length)
                            output.write(buffer.array(), 0, length * 4)
                            offset += length
                        }
                    }
                }
            }
            val bytes = ByteArrayOutputStream((samples.size / tempo * 4).toInt() + 65536)
            running.inputStream.use { it.copyTo(bytes) }
            writer.join()
            if (!running.waitFor(30, TimeUnit.SECONDS) || running.exitValue() != 0) return null
            val floats = ByteBuffer.wrap(bytes.toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val length = floats.remaining() - floats.remaining() % channels
            if (length == 0) null else FloatArray(length).also { floats.get(it) }
        } catch (e: Exception) {
            Logger.warn(TAG, "Rubber Band processing unavailable: ${e.message}")
            null
        } finally {
            process?.destroy()
        }
    }
}
