package com.leaf.osuradio.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.leaf.osuradio.R
import com.leaf.osuradio.ui.components.glowColor

private const val ART_WIDTH = 841f
private const val ART_HEIGHT = 1735f
private const val TEXT_SIZE = 37.15f

@Composable
fun LoadingScreen(message: String, progress: Float) {
    val primary = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onBackground
    val assets = LocalContext.current.assets
    val poppins = remember { FontFamily(Font("fonts/poppins-bold.ttf", assets, FontWeight.Bold)) }

    val shown by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(300, easing = LinearEasing),
        label = "loading_progress"
    )
    val shimmer by rememberInfiniteTransition(label = "loading").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "shimmer"
    )

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center
    ) {
        val unit = minOf(maxWidth / ART_WIDTH, maxHeight / ART_HEIGHT)
        fun fromCenter(artY: Float) = unit * (artY - ART_HEIGHT / 2f)

        Image(
            painter = painterResource(R.drawable.bg_loading),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            colorFilter = ColorFilter.tint(glowColor()),
            modifier = Modifier.fillMaxSize()
        )
        Image(
            painter = painterResource(R.drawable.loading_logo),
            contentDescription = "osu!radio logo",
            modifier = Modifier
                .offset(y = fromCenter(840f))
                .size(width = unit * 307f, height = unit * 304f)
        )

        val fontSize = with(LocalDensity.current) { (unit * TEXT_SIZE).toSp() }
        val split = message.indexOf(' ').let { if (it < 0) message.length else it }
        Text(
            text = buildAnnotatedString {
                append(message.substring(0, split))
                withStyle(SpanStyle(color = textColor.copy(alpha = 0.58f))) {
                    append(message.substring(split))
                }
            },
            style = TextStyle(fontFamily = poppins, fontWeight = FontWeight.Bold, fontSize = fontSize),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .offset(y = fromCenter(1082f))
                .width(unit * 760f)
        )

        Box(
            modifier = Modifier
                .offset(y = fromCenter(1141.5f))
                .size(width = unit * 314f, height = unit * 16f)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(color = primary.copy(alpha = 0.18f), cornerRadius = radius)
                val filled = size.width * shown
                if (filled > 0f) {
                    val path = Path().apply {
                        addRoundRect(RoundRect(0f, 0f, maxOf(filled, size.height), size.height, radius))
                    }
                    clipPath(path) {
                        drawRect(color = primary)
                        val band = size.width * 0.3f
                        val start = -band + (filled + band) * shimmer
                        drawRect(
                            brush = Brush.horizontalGradient(
                                listOf(Color.Transparent, Color.White.copy(alpha = 0.35f), Color.Transparent),
                                startX = start,
                                endX = start + band
                            ),
                            topLeft = Offset(start, 0f),
                            size = Size(band, size.height)
                        )
                    }
                }
            }
        }
    }
}
