package com.osuradio.app.ui.components

import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.runtime.remember
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import com.osuradio.app.ui.theme.OsuPink

@Composable
fun glowColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    if (primary.toArgb() == OsuPink.toArgb()) return Color(0xFFFF0084)
    val hsv = FloatArray(3)
    java.awt.Color.RGBtoHSB(
        (primary.red * 255f).toInt(),
        (primary.green * 255f).toInt(),
        (primary.blue * 255f).toInt(),
        hsv
    )
    if (hsv[1] > 0.2f) hsv[1] = 1f
    hsv[2] = 1f
    return Color(java.awt.Color.HSBtoRGB(hsv[0], hsv[1], hsv[2]))
}

@Composable
fun AppBackground(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Image(
            painter = resourcePainter("bg_screen.png"),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            colorFilter = ColorFilter.tint(glowColor()),
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun resourcePainter(name: String): Painter = remember(name) {
    val bytes = object {}.javaClass.getResourceAsStream("/drawable/$name")!!.use { it.readBytes() }
    BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
}
