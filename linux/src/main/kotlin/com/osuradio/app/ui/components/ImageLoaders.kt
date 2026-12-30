package com.osuradio.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

private val imageCache = object {
    private val lock = Any()
    private val map = LinkedHashMap<String, ImageBitmap>(0, 0.75f, true)
    private val maxBytes = 96L * 1024 * 1024
    private var totalBytes = 0L

    private fun sizeOf(bitmap: ImageBitmap): Long = bitmap.width.toLong() * bitmap.height * 4

    fun get(key: String): ImageBitmap? = synchronized(lock) { map[key] }

    fun put(key: String, bitmap: ImageBitmap) = synchronized(lock) {
        map.put(key, bitmap)?.let { totalBytes -= sizeOf(it) }
        totalBytes += sizeOf(bitmap)
        val iterator = map.entries.iterator()
        while (totalBytes > maxBytes && map.size > 1 && iterator.hasNext()) {
            totalBytes -= sizeOf(iterator.next().value)
            iterator.remove()
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
private val imageDispatcher = Dispatchers.IO.limitedParallelism(4)

private fun decodeScaled(bytes: ByteArray, targetSize: Int): ImageBitmap {
    val source = Image.makeFromEncoded(bytes)
    try {
        val scale = targetSize.toFloat() / minOf(source.width, source.height)
        if (scale >= 1f) return source.toComposeImageBitmap()
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale).roundToInt().coerceAtLeast(1)
        val surface = Surface.makeRasterN32Premul(width, height)
        try {
            surface.canvas.drawImageRect(
                source,
                Rect.makeWH(source.width.toFloat(), source.height.toFloat()),
                Rect.makeWH(width.toFloat(), height.toFloat()),
                FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                null,
                true
            )
            val scaled = surface.makeImageSnapshot()
            try {
                return scaled.toComposeImageBitmap()
            } finally {
                scaled.close()
            }
        } finally {
            surface.close()
        }
    } finally {
        source.close()
    }
}

private val imageClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
}

private fun isRemoteUrl(model: String): Boolean = model.startsWith("http://") || model.startsWith("https://")

private fun loadImageBitmap(model: String, targetSize: Int): ImageBitmap? {
    val key = "$targetSize:$model"
    imageCache.get(key)?.let { return it }
    val bytes = when {
        isRemoteUrl(model) -> runCatching {
            val request = Request.Builder().url(model).build()
            imageClient.newCall(request).execute().use { it.body?.bytes() }
        }.getOrNull()
        else -> runCatching { File(model).readBytes() }.getOrNull()
    }
    val bitmap = bytes?.let { runCatching { decodeScaled(it, targetSize) }.getOrNull() }
    if (bitmap != null) imageCache.put(key, bitmap)
    return bitmap
}

/**
 * Desktop replacement for Coil's AsyncImage. Loads both local file paths and
 * remote URLs. Renders nothing while loading and on failure, so callers should
 * provide their own placeholder behind it.
 */
@Composable
fun OsuImage(
    model: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    targetSize: Int = 256
) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, model, targetSize) {
        value = if (model != null) {
            withContext(imageDispatcher) { loadImageBitmap(model, targetSize) }
        } else null
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    }
}

internal fun preloadImage(model: String) {
    loadImageBitmap(model, 256)
}
