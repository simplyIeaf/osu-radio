package com.leaf.osuradio.discord

internal object NativeDiscord {
    const val SUCCEEDED = 1
    const val FAILED = -1

    external fun create(applicationId: Long)
    external fun update(
        name: ByteArray,
        details: ByteArray,
        state: ByteArray,
        startMs: Long,
        endMs: Long,
        largeImage: ByteArray?
    )
    external fun clear()
    external fun runCallbacks(): Int
    external fun destroy()
}
