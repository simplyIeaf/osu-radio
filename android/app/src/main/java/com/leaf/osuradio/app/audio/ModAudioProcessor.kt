package com.leaf.osuradio.audio

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs

@OptIn(UnstableApi::class)
class ModAudioProcessor : BaseAudioProcessor() {
    private var speed = 1f
    private var pitch = 1f
    private var engine: ModEngine? = null
    private var drained = false

    fun setParameters(speed: Float, pitch: Float) {
        this.speed = speed
        this.pitch = pitch
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        super.isActive() && (abs(speed - 1f) >= THRESHOLD || abs(pitch - 1f) >= THRESHOLD)

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        engine?.process(inputBuffer, ::replaceOutputBuffer)
    }

    override fun getOutput(): ByteBuffer {
        val output = super.getOutput()
        if (output.hasRemaining() || !super.isEnded() || drained) return output
        drained = true
        engine?.drain(::replaceOutputBuffer)
        return super.getOutput()
    }

    override fun isEnded(): Boolean = drained && super.isEnded()

    override fun onFlush() {
        drained = false
        engine?.release()
        engine = if (!isActive()) {
            null
        } else if (abs(speed - pitch) < THRESHOLD) {
            ResampleEngine(inputAudioFormat.channelCount, speed)
        } else {
            StretchEngine(inputAudioFormat.channelCount, inputAudioFormat.sampleRate, speed, pitch)
        }
    }

    override fun onReset() {
        engine?.release()
        engine = null
        speed = 1f
        pitch = 1f
    }

    private companion object {
        const val THRESHOLD = 0.001f
    }
}
