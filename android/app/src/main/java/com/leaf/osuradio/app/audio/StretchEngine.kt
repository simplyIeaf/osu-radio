package com.leaf.osuradio.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal class StretchEngine(
    private val channels: Int,
    sampleRate: Int,
    private val speed: Float,
    pitch: Float
) : ModEngine {
    private val frameBytes = channels * 2
    private var handle = NativeStretch.create(channels, sampleRate, pitch)
    private val inputLatency = NativeStretch.inputLatency(handle)
    private val outputLatency = NativeStretch.outputLatency(handle)
    private var inputFrames = 0L
    private var outputFrames = 0L
    private var skipFrames = outputLatency + (inputLatency / speed).roundToInt()
    private var scratch = ByteBuffer.allocateDirect(0)

    override fun process(input: ByteBuffer, allocate: (Int) -> ByteBuffer) {
        val count = input.remaining() / frameBytes
        if (count == 0) return
        inputFrames += count
        val produced = ((inputFrames / speed.toDouble()).toLong() - outputFrames).toInt()
        ensureScratch(produced * frameBytes)
        NativeStretch.process(handle, input, input.position(), count, scratch, 0, produced)
        input.position(input.position() + count * frameBytes)
        outputFrames += produced
        emit(produced, allocate)
    }

    override fun drain(allocate: (Int) -> ByteBuffer) {
        if (inputFrames == 0L) return
        val total = ((inputFrames + inputLatency) / speed.toDouble()).roundToLong()
        val produced = (total - outputFrames).toInt().coerceAtLeast(0)
        ensureScratch((produced + outputLatency) * frameBytes)
        NativeStretch.process(handle, null, 0, inputLatency, scratch, 0, produced)
        NativeStretch.flush(handle, scratch, produced * frameBytes, outputLatency)
        emit(produced + outputLatency, allocate)
    }

    override fun release() {
        if (handle != 0L) NativeStretch.destroy(handle)
        handle = 0L
    }

    private fun emit(frames: Int, allocate: (Int) -> ByteBuffer) {
        val skipped = min(skipFrames, frames)
        skipFrames -= skipped
        val bytes = (frames - skipped) * frameBytes
        if (bytes == 0) return
        val output = allocate(bytes)
        scratch.limit(frames * frameBytes)
        scratch.position(skipped * frameBytes)
        output.put(scratch)
        output.flip()
        scratch.clear()
    }

    private fun ensureScratch(bytes: Int) {
        if (scratch.capacity() < bytes) scratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        scratch.clear()
    }
}
