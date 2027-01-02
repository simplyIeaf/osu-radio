package com.osuradio.app.audio

import com.osuradio.app.data.ModSettings
import com.osuradio.app.data.Song
import com.osuradio.app.data.SongMod
import com.osuradio.app.utils.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import kotlin.math.abs
import kotlin.math.tanh

/**
 * Full desktop audio engine. Decodes the whole song into memory once, then a
 * playback thread reads it with windowed-sinc interpolation, while mods that
 * change tempo and pitch independently are rendered with Rubber Band. Also has
 * a live 5-band equalizer, loudness gain, volume fades (audio transitions) and
 * sleep-timer friendly playback.
 */
class DesktopPlayer(
    private val scope: CoroutineScope
) {
    interface Listener {
        fun onIsPlayingChanged(isPlaying: Boolean)
        fun onSongEnded()
        fun onPlaybackFailed()
    }

    private val TAG = "DesktopPlayer"
    private val lock = Object()

    private var listener: Listener? = null

    private var buffer: FloatArray? = null
    private var bufferStretch = 1f
    private var channels = 2
    private var sampleRate = 44100f
    private var bufferIndex = 0L               // current read position in frames
    private var advance = 1.0                  // read step per output frame (pitch)
    private var rampStart = 1.0
    private var rampEnd = 1.0
    private var rampActive = false
    private var baked: Pair<Float, Float>? = null
    private var preparing = false
    private var interpolator: SincInterpolator? = null
    private var fraction = 0.0
    private var currentSongId: String? = null
    private var playToken = 0
    private var decodedSongId: String? = null
    private var decodedSamples: FloatArray? = null
    private var decodedChannels = 2
    private var decodedSampleRate = 44100f

    private var playing = false
    @Volatile private var stopped = false
    private var thread: Thread? = null

    private var baseVolume = 1f
    private var currentVolume = 1f
    private var volumeGoal = 1f
    private var fadeActive = false
    private var fadeSteps = 0
    private var fadeCounter = 0
    private var fadeStartVolume = 1f
    private var pauseToken = 0

    private var loudnessEnabled = false
    private var loudnessGainDb = 3
    private var loudnessGain = 1f

    private var eq: EqualizerProcessor? = null
    private var eqEnabled = false
    private var eqLevels: List<Int> = List(5) { 0 }

    private var line: SourceDataLine? = null
    private var lineRate = 0f
    @Volatile private var outputMixer: Mixer.Info? = null

    private var rampJob: Job? = null
    private var endedNotified = false

    fun setListener(listener: Listener?) {
        synchronized(lock) { this.listener = listener }
    }

    fun configureAudioOutput(deviceId: String, compatibility: Boolean) {
        val resolved = when {
            compatibility -> AudioDevices.compatibleMixer()
            deviceId.isNotEmpty() -> AudioDevices.byId(deviceId)
            else -> AudioDevices.modernMixer()
        }
        synchronized(lock) {
            outputMixer = resolved
            line?.stop()
            line?.close()
            line = null
            lineRate = 0f
        }
    }

    fun isLoaded(): Boolean = synchronized(lock) { buffer != null }

    // ── Public control API ────────────────────────────────────────────────────

    /**
     * Decodes + stretches a song and starts playing it from [startPositionMs].
     * When [startPlaying] is false the song is loaded and paused, so a paused
     * listener can change to a mod that needs a re-stretch without playback
     * starting on its own once the decode finishes.
     */
    fun play(song: Song, modSettings: ModSettings, startPositionMs: Long = 0L, startPlaying: Boolean = true) {
        val token: Int
        synchronized(lock) {
            token = ++playToken
            currentSongId = song.id
            stopped = false
            rampJob?.cancel()
            // Stop current output immediately so the previous mod is never heard
            // while the new one is being prepared.
            buffer = null
            preparing = startPlaying
            playing = false
            endedNotified = false
            fadeActive = false
            currentVolume = 0f
            volumeGoal = 0f
            lock.notifyAll()
        }
        scope.launch(Dispatchers.IO) {
            try {
                val (decoded, decodeChannels, decodeRate) = getDecoded(song)
                val (tempo, pitch) = resolveModParams(modSettings)
                val isRampActive = modSettings.activeMod == SongMod.WIND_UP ||
                        modSettings.activeMod == SongMod.WIND_DOWN
                val decoupled = !isRampActive && abs(tempo - pitch) > 0.002f
                var stretched = decoded
                var baseAdvance = if (isRampActive) 1f else pitch
                if (decoupled) {
                    val rendered = FfmpegStretcher.process(decoded, decodeChannels, decodeRate, tempo, pitch)
                    if (rendered != null) {
                        stretched = rendered
                        baseAdvance = 1f
                    } else {
                        stretched = TimeStretcher.stretch(decoded, decodeChannels, decodeRate, pitch / tempo)
                    }
                }
                val actualStretch = if (stretched === decoded) 1.0 else stretched.size.toDouble() / decoded.size.toDouble()

                val totalFrames = stretched.size / decodeChannels
                val startFrame = if (startPositionMs > 0 && totalFrames > 0) {
                    (startPositionMs * decodeRate * actualStretch / 1000.0).toLong()
                        .coerceIn(0L, (totalFrames - 1).toLong())
                } else 0L

                val committed = synchronized(lock) {
                    if (token != playToken) return@launch
                    preparing = false
                    buffer = stretched
                    bufferStretch = actualStretch.toFloat()
                    channels = decodeChannels
                    sampleRate = decodeRate
                    bufferIndex = startFrame.coerceAtLeast(0L)
                    rampActive = isRampActive
                    baked = if (decoupled) tempo to pitch else null
                    rampStart = 1.0
                    rampEnd = when (modSettings.activeMod) {
                        SongMod.WIND_UP -> 1.8
                        SongMod.WIND_DOWN -> 0.6
                        else -> tempo.toDouble()
                    }
                    advance = if (rampActive) rampStart else baseAdvance.toDouble()
                    if (rampActive) startRampLocked()
                    eq = EqualizerProcessor(sampleRate, channels)
                    eq?.setEnabled(eqEnabled)
                    eq?.setBandLevels(eqLevels)
                    loudnessGain = if (loudnessEnabled) Math.pow(10.0, loudnessGainDb / 20.0).toFloat() else 1f
                    endedNotified = false
                    if (startPlaying) {
                        playing = true
                        // Fade in from silence.
                        volumeGoal = baseVolume
                        fadeStartVolume = 0f
                        currentVolume = 0f
                        fadeActive = true
                        fadeSteps = 12
                        fadeCounter = 0
                    } else {
                        playing = false
                        currentVolume = 0f
                        volumeGoal = 0f
                        fadeActive = false
                    }
                    lock.notifyAll()
                    true
                }
                if (committed) {
                    ensureThread()
                    if (startPlaying) scope.launch { listener?.onIsPlayingChanged(true) }
                }
            } catch (e: Exception) {
                Logger.error(TAG, "Failed to prepare ${song.title}", e)
                val failed = synchronized(lock) {
                    if (token != playToken) return@launch
                    preparing = false
                    playing = false
                    lock.notifyAll()
                    true
                }
                if (failed) listener?.onPlaybackFailed()
            }
        }
    }

    /** Returns the decoded PCM for [song], reusing the last decode for the same song. */
    private fun getDecoded(song: Song): Triple<FloatArray, Int, Float> {
        val cached = synchronized(lock) {
            if (decodedSongId == song.id && decodedSamples != null) {
                Triple(decodedSamples!!, decodedChannels, decodedSampleRate)
            } else null
        }
        if (cached != null) return cached
        val decoded = AudioDecoder.decode(File(song.audioPath))
        synchronized(lock) {
            decodedSongId = song.id
            decodedSamples = decoded.samples
            decodedChannels = decoded.channels
            decodedSampleRate = decoded.sampleRate
        }
        return Triple(decoded.samples, decoded.channels, decoded.sampleRate)
    }

    /** Fades out over [fadeMs] and then starts [song] (used for audio transitions). */
    fun fadeOutThenPlay(song: Song, modSettings: ModSettings, fadeMs: Long, startPositionMs: Long = 0L) {
        synchronized(lock) {
            if (playing && buffer != null) {
                volumeGoal = 0f
                fadeStartVolume = currentVolume
                fadeActive = true
                fadeSteps = (fadeMs / 16).toInt().coerceAtLeast(4)
                fadeCounter = 0
            }
        }
        scope.launch {
            delay(fadeMs)
            play(song, modSettings, startPositionMs)
        }
    }

    fun pause() {
        val token: Int
        synchronized(lock) {
            if (!playing) return
            token = ++pauseToken
            volumeGoal = 0f
            fadeStartVolume = currentVolume
            fadeActive = true
            fadeSteps = 12
            fadeCounter = 0
        }
        scope.launch {
            delay(200)
            val shouldPause = synchronized(lock) {
                if (pauseToken != token) {
                    false
                } else {
                    playing = false
                    fadeActive = false
                    currentVolume = 0f
                    volumeGoal = 0f
                    lock.notifyAll()
                    true
                }
            }
            if (shouldPause) listener?.onIsPlayingChanged(false)
        }
    }

    fun resume() {
        synchronized(lock) {
            if (playing || buffer == null) return
            ++pauseToken
            playing = true
            if (currentVolume < baseVolume - 0.02f) {
                volumeGoal = baseVolume
                fadeStartVolume = currentVolume
                fadeActive = true
                fadeSteps = 12
                fadeCounter = 0
            } else {
                currentVolume = baseVolume
                volumeGoal = baseVolume
            }
            lock.notifyAll()
        }
        scope.launch { listener?.onIsPlayingChanged(true) }
    }

    fun pauseResume() {
        synchronized(lock) { if (playing) pause() else resume() }
    }

    fun isPlaying(): Boolean = synchronized(lock) { playing }

    fun isPreparing(): Boolean = synchronized(lock) { preparing }

    fun currentPositionMs(): Long = synchronized(lock) {
        if (sampleRate <= 0f || bufferStretch <= 0f) 0L
        else (bufferIndex * 1000.0 / (sampleRate * bufferStretch)).toLong()
    }

    fun playbackSpeed(): Float = synchronized(lock) {
        val speed = if (bufferStretch > 0f) (advance / bufferStretch).toFloat() else 1f
        if (speed > 0f) speed else 1f
    }

    fun seekTo(positionMs: Long) {
        synchronized(lock) {
            val buf = buffer ?: return
            val frames = buf.size / channels
            bufferIndex = if (frames > 0) {
                (positionMs * sampleRate * bufferStretch / 1000.0).toLong()
                    .coerceIn(0L, (frames - 1).toLong())
            } else 0L
            endedNotified = false
            lock.notifyAll()
        }
    }

    fun setVolume(volume: Float) {
        synchronized(lock) {
            baseVolume = volume.coerceIn(0f, 1f)
            volumeGoal = baseVolume
        }
    }

    /**
     * Applies a new mod live. Ramps and pure (coupled) speed changes are cheap
     * and handled in-place; decoupled mods (tempo != pitch) need a new stretch,
     * so the caller (ViewModel) re-calls [play] with the same position instead.
     *
     * @return true if applied in-place, false if a re-stretch is required.
     */
    fun applyMod(modSettings: ModSettings): Boolean {
        synchronized(lock) {
            rampJob?.cancel()
            if (buffer == null) return false
            val (tempo, pitch) = resolveModParams(modSettings)
            rampActive = modSettings.activeMod == SongMod.WIND_UP || modSettings.activeMod == SongMod.WIND_DOWN
            if (rampActive) {
                if (baked != null) return false
                rampStart = 1.0
                rampEnd = when (modSettings.activeMod) {
                    SongMod.WIND_UP -> 1.8
                    SongMod.WIND_DOWN -> 0.6
                    else -> tempo.toDouble()
                }
                advance = rampStart
                startRampLocked()
                return true
            }
            if (abs(tempo - pitch) > 0.002f) return baked == (tempo to pitch)
            if (baked != null) return false
            advance = pitch.toDouble()
            return true
        }
    }

    fun setEqualizer(enabled: Boolean, levels: List<Int>) {
        synchronized(lock) {
            eqEnabled = enabled
            eqLevels = levels
            eq?.setEnabled(enabled)
            eq?.setBandLevels(levels)
        }
    }

    fun setLoudness(enabled: Boolean, gainDb: Int) {
        synchronized(lock) {
            loudnessEnabled = enabled
            loudnessGainDb = gainDb
            loudnessGain = if (enabled) Math.pow(10.0, gainDb / 20.0).toFloat() else 1f
        }
    }

    /** Immediate stop (used on shutdown / queue rebuild). */
    fun stop() {
        synchronized(lock) {
            stopped = true
            playing = false
            buffer = null
            bufferStretch = 1f
            baked = null
            preparing = false
            currentSongId = null
            rampJob?.cancel()
            lock.notifyAll()
        }
        stopLine()
    }

    fun release() {
        stop()
        synchronized(lock) {
            decodedSamples = null
            decodedSongId = null
        }
    }

    // ── Internals ─────────────────────────────────────────────────────────────

    private fun startRampLocked() {
        rampJob?.cancel()
        rampJob = scope.launch {
            repeat(60) { i ->
                while (!isPlaying()) delay(200)
                delay(45_000L / 60)
                val fraction = (i + 1) / 60f
                synchronized(lock) {
                    advance = rampStart + (rampEnd - rampStart) * fraction
                }
            }
        }
    }

    private fun resolveModParams(modSettings: ModSettings): Pair<Float, Float> = when (modSettings.activeMod) {
        SongMod.NONE -> 1.0f to 1.0f
        SongMod.DAYCORE -> 0.75f to 0.75f
        SongMod.NIGHTCORE -> 1.5f to 1.5f
        SongMod.DOUBLE_TIME -> 1.5f to 1.0f
        SongMod.HALF_TIME -> 0.75f to 1.0f
        SongMod.WIND_UP -> 1.3f to 1.1f
        SongMod.WIND_DOWN -> 0.8f to 0.9f
        SongMod.BASS_BOOST -> 1.0f to 0.85f
        SongMod.VAPORWAVE -> 0.7f to 0.7f
        SongMod.CUSTOM_SPEED -> modSettings.customSpeed to modSettings.customSpeed
    }

    private fun ensureThread() {
        synchronized(lock) {
            if (thread == null || thread?.isAlive != true) {
                stopped = false
                thread = Thread { runLoop() }.apply {
                    isDaemon = true
                    name = "osu-radio-audio"
                    start()
                }
            }
        }
    }

    private fun runLoop() {
        while (true) {
            val framesToWrite: Int
            val chunk: FloatArray
            synchronized(lock) {
                while (true) {
                    if (stopped) return
                    val buf = buffer
                    if (buf == null || !playing) {
                        lock.wait()
                        continue
                    }
                    break
                }
                chunk = FloatArray(1024 * channels)
                framesToWrite = fillChunk(chunk)
                updateFadeLocked()
            }

            if (framesToWrite <= 0) {
                val notifyEnded = synchronized(lock) {
                    if (endedNotified) {
                        false
                    } else {
                        endedNotified = true
                        playing = false
                        true
                    }
                }
                if (notifyEnded) {
                    scope.launch { listener?.onSongEnded() }
                }
                // Whether or not this was the first time the end was reached, wait
                // for the next play()/seekTo() instead of spinning the CPU.
                synchronized(lock) {
                    try { lock.wait() } catch (_: InterruptedException) { return }
                }
                continue
            }

            val chunkNs = framesToWrite.toLong() * 1000000000L / sampleRate.toLong()
            val t0 = System.nanoTime()
            val written = writeToLine(chunk, framesToWrite)
            val remainingNs = if (written) 0L else chunkNs - (System.nanoTime() - t0)
            if (remainingNs > 0) {
                try {
                    Thread.sleep(remainingNs / 1000000, (remainingNs % 1000000).toInt())
                } catch (_: InterruptedException) {
                    return
                }
            }
        }
    }

    /** Reads interleaved frames into [chunk] at the current [advance]/pitch. Must hold [lock]. */
    private fun fillChunk(chunk: FloatArray): Int {
        val buf = buffer ?: return 0
        val frames = buf.size / channels
        val eqProcessor = eq
        val gain = loudnessGain
        var out = 0
        var idx = bufferIndex.toDouble() + if (advance == 1.0) 0.0 else fraction
        var written = 0
        val maxFrames = chunk.size / channels

        val exact = abs(advance - 1.0) < 1e-6 && idx == idx.toInt().toDouble()
        val sinc = if (exact) null else interpolatorFor(advance)

        for (f in 0 until maxFrames) {
            val i0 = idx.toInt()
            if (i0 >= frames - 1) break
            if (sinc == null) {
                for (c in 0 until channels) chunk[out + c] = buf[i0 * channels + c] * gain
            } else {
                sinc.read(buf, channels, idx, chunk, out, gain)
            }
            out += channels
            idx += advance
            written++
        }
        eqProcessor?.process(chunk, 0, written)

        val v = currentVolume
        if (v != 1f) {
            for (i in 0 until written * channels) chunk[i] *= v
        }
        bufferIndex = idx.toLong()
        fraction = idx - bufferIndex
        return written
    }

    private fun interpolatorFor(step: Double): SincInterpolator {
        val current = interpolator
        if (current != null && abs(current.cutoff - SincInterpolator.cutoffFor(step)) < 0.01) return current
        return SincInterpolator(step).also { interpolator = it }
    }

    private fun updateFadeLocked() {
        if (!fadeActive) return
        fadeCounter++
        val t = (fadeCounter.toFloat() / fadeSteps).coerceAtMost(1f)
        currentVolume = fadeStartVolume + (volumeGoal - fadeStartVolume) * t
        if (fadeCounter >= fadeSteps) {
            fadeActive = false
            currentVolume = volumeGoal
        }
    }

    private fun writeToLine(chunk: FloatArray, frames: Int): Boolean {
        try {
            var l = line
            if (l == null || lineRate != sampleRate) {
                stopLine()
                val format = AudioFormat(
                    AudioFormat.Encoding.PCM_SIGNED,
                    sampleRate,
                    16,
                    channels,
                    channels * 2,
                    sampleRate,
                    false
                )
                val mixer = outputMixer
                l = try {
                    if (mixer != null) AudioSystem.getSourceDataLine(format, mixer)
                    else AudioSystem.getSourceDataLine(format)
                } catch (_: Exception) {
                    AudioSystem.getSourceDataLine(format)
                }
                l.open(format, 4096 * channels * 2)
                l.start()
                synchronized(lock) {
                    line = l
                    lineRate = sampleRate
                }
            }
            val bytes = ByteArray(frames * channels * 2)
            var b = 0
            var i = 0
            val n = frames * channels
            while (i < n) {
                val s = (limit(chunk[i]) * 32767f).toInt().coerceIn(-32768, 32767)
                bytes[b++] = (s and 0xFF).toByte()
                bytes[b++] = ((s shr 8) and 0xFF).toByte()
                i++
            }
            l.write(bytes, 0, bytes.size)
            return true
        } catch (e: Exception) {
            // No audio device or audio error — silently keep the timeline moving.
            Logger.warn(TAG, "Audio output unavailable: ${e.message}")
            return false
        }
    }

    private fun limit(value: Float): Float {
        val magnitude = abs(value)
        if (magnitude <= 0.95f) return value
        return Math.copySign(0.95f + 0.05f * tanh((magnitude - 0.95f) / 0.05f), value)
    }

    private fun stopLine() {
        try {
            synchronized(lock) {
                line?.drain()
                line?.stop()
                line?.close()
                line = null
                lineRate = 0f
            }
        } catch (_: Exception) {
        }
    }
}
