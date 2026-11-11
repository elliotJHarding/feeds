package com.harding.feeds.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * A sun - day naps, the partner of [MoonGlyph] for night sleep. A disc and eight short rays,
 * hand-drawn to match the app's other Canvas glyphs.
 *
 * The rays stop short of the disc, so at 14dp the glyph reads as a sun and not as a cog.
 */
@Composable
fun SunGlyph(color: Color, modifier: Modifier = Modifier, glyphSize: Dp = 14.dp) {
    Canvas(modifier.size(glyphSize)) {
        val r = size.minDimension / 2f
        val centre = Offset(size.width / 2f, size.height / 2f)

        drawCircle(color = color, radius = r * 0.42f, center = centre)

        val rayWidth = r * 0.16f
        repeat(RAYS) { i ->
            val angle = Math.PI * 2 * i / RAYS
            fun at(distance: Float) = Offset(
                centre.x + (cos(angle) * distance).toFloat(),
                centre.y + (sin(angle) * distance).toFloat(),
            )
            drawLine(
                color = color,
                start = at(r * 0.62f),
                end = at(r - rayWidth / 2f),
                strokeWidth = rayWidth,
                cap = StrokeCap.Round,
            )
        }
    }
}

private const val RAYS = 8
