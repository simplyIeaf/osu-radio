package com.leaf.osuradio.audio

import java.nio.ByteBuffer

internal interface ModEngine {
    fun process(input: ByteBuffer, allocate: (Int) -> ByteBuffer)
    fun drain(allocate: (Int) -> ByteBuffer)
    fun release()
}
