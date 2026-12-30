package com.leaf.osuradio.ui.components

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
import androidx.compose.ui.res.painterResource
import com.leaf.osuradio.R
import com.leaf.osuradio.ui.theme.OsuPink

@Composable
fun glowColor(): Color {
    val primary = MaterialTheme.colorScheme.primary
    if (primary.toArgb() == OsuPink.toArgb()) return Color(0xFFFF0084)
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(primary.toArgb(), hsv)
    if (hsv[1] > 0.2f) hsv[1] = 1f
    hsv[2] = 1f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

@Composable
fun AppBackground(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Image(
            painter = painterResource(R.drawable.bg_screen),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            colorFilter = ColorFilter.tint(glowColor()),
            modifier = Modifier.fillMaxSize()
        )
    }
}
