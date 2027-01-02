package com.osuradio.app.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

class SincInterpolator(step: Double) {
    val cutoff = cutoffFor(step)
    private val half = ceil(16.0 * max(1.0, step)).toInt()
    private val taps = half * 2
    private val table = Array(PHASES + 1) { phase ->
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

    fun read(source: FloatArray, channels: Int, position: Double, target: FloatArray, offset: Int, gain: Float) {
        val frames = source.size / channels
        val base = position.toInt()
        val scaled = (position - base) * PHASES
        val phase = scaled.toInt()
        val blend = (scaled - phase).toFloat()
        val first = table[phase]
        val second = table[phase + 1]
        for (c in 0 until channels) target[offset + c] = 0f
        for (t in 0 until taps) {
            val frame = base - half + 1 + t
            if (frame < 0 || frame >= frames) continue
            val weight = (first[t] + (second[t] - first[t]) * blend) * gain
            for (c in 0 until channels) target[offset + c] += source[frame * channels + c] * weight
        }
    }

    companion object {
        private const val PHASES = 512

        fun cutoffFor(step: Double): Double = if (step > 1.0) 0.95 / step else 0.97
    }
}
