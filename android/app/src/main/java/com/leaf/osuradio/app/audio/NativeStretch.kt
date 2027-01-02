package com.leaf.osuradio.audio

import java.nio.ByteBuffer

internal object NativeStretch {
    init {
        System.loadLibrary("osuradiostretch")
    }

    external fun create(channels: Int, sampleRate: Int, pitch: Float): Long
    external fun inputLatency(handle: Long): Int
    external fun outputLatency(handle: Long): Int
    external fun process(
        handle: Long,
        input: ByteBuffer?,
        inputOffset: Int,
        inputFrames: Int,
        output: ByteBuffer,
        outputOffset: Int,
        outputFrames: Int
    )
    external fun flush(handle: Long, output: ByteBuffer, outputOffset: Int, outputFrames: Int)
    external fun destroy(handle: Long)
}
