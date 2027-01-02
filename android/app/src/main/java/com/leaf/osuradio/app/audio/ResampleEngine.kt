package com.leaf.osuradio.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.tanh

internal class ResampleEngine(private val channels: Int, ratio: Float) : ModEngine {
    private val step = ratio.toDouble()
    private val cutoff = if (ratio > 1f) 0.95 / ratio else 0.97
    private val half = ceil(16.0 * max(1.0, step)).toInt()
    private val taps = half * 2
    private val table = buildTable()
    private var history = FloatArray((taps + 4096) * channels)
    private var frames = half
    private var position = half.toDouble()
    private val accumulator = FloatArray(channels)

    override fun process(input: ByteBuffer, allocate: (Int) -> ByteBuffer) {
        val count = input.remaining() / (channels * 2)
        if (count == 0) return
        ensure(frames + count)
        val source = input.asReadOnlyBuffer().order(ByteOrder.nativeOrder()).asShortBuffer()
        val offset = frames * channels
        for (i in 0 until count * channels) history[offset + i] = source.get() / 32768f
        input.position(input.position() + count * channels * 2)
        frames += count
        render((frames - half).toDouble(), allocate)
    }

    override fun drain(allocate: (Int) -> ByteBuffer) {
        val end = frames.toDouble()
        ensure(frames + half)
        history.fill(0f, frames * channels, (frames + half) * channels)
        frames += half
        render(end, allocate)
    }

    override fun release() = Unit

    private fun render(limit: Double, allocate: (Int) -> ByteBuffer) {
        if (position >= limit) return
        val count = ceil((limit - position) / step).toInt()
        val output = allocate(count * channels * 2)
        var written = 0
        while (position < limit && written < count) {
            val base = position.toInt()
            val scaled = (position - base) * PHASES
            val phase = scaled.toInt()
            val blend = (scaled - phase).toFloat()
            val first = table[phase]
            val second = table[phase + 1]
            val start = (base - half + 1) * channels
            accumulator.fill(0f)
            for (t in 0 until taps) {
                val weight = first[t] + (second[t] - first[t]) * blend
                for (c in 0 until channels) accumulator[c] += history[start + t * channels + c] * weight
            }
            for (c in 0 until channels) output.putShort(toPcm(accumulator[c]))
            position += step
            written++
        }
        output.flip()
        val drop = min(position.toInt() - half, frames)
        if (drop > 0) {
            history.copyInto(history, 0, drop * channels, frames * channels)
            frames -= drop
            position -= drop
        }
    }

    private fun ensure(required: Int) {
        if (required * channels > history.size) history = history.copyOf(required * channels * 2)
    }

    private fun buildTable(): Array<FloatArray> = Array(PHASES + 1) { phase ->
        val fraction = phase.toDouble() / PHASES
        val row = DoubleArray(taps) { t ->
            val distance = t - half + 1 - fraction
            val window = 0.42 + 0.5 * cos(PI * distance / half) + 0.08 * cos(2 * PI * distance / half)
            val argument = PI * cutoff * distance
            val sinc = if (abs(argument) < 1e-9) 1.0 else sin(argument) / argument
            if (abs(distance) >= half) 0.0 else sinc * window
        }
        val total = row.sum()
        FloatArray(taps) { (row[it] / total).toFloat() }
    }

    private fun toPcm(value: Float): Short {
        val magnitude = abs(value)
        val limited = if (magnitude > 0.95f) sign(value) * (0.95f + 0.05f * tanh((magnitude - 0.95f) / 0.05f)) else value
        return (limited * 32767f).roundToInt().coerceIn(-32768, 32767).toShort()
    }

    private companion object {
        const val PHASES = 512
    }
}
