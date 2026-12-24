package com.cozooo.dlc_manager.app

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import com.cozooo.dlc_manager.theme.DlcColors

@Composable
internal fun LauncherLandscape(modifier: Modifier) {
    val palette = DlcColors
    val accent = palette.LauncherAccent
    val meadow = when (palette.style) {
        "arcade" -> Color(0xFFE593AF)
        "industrial" -> Color(0xFF70CBB2)
        else -> Color(0xFF9BCD73)
    }
    Canvas(modifier) {
        val unit = minOf(size.width / 446f, size.height / 354f)
        if (unit <= 0) return@Canvas
        withTransform({
            translate(center.x, center.y)
            scale(unit, unit, Offset.Zero)
        }) {
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = .18f), Color.Transparent),
                center = Offset(66f, -60f), radius = 169f), radius = 169f, center = Offset(66f, -60f))
            drawRect(accent, Offset(78f, -127f), Size(54f, 54f))
            val mist = lerp(palette.Bg, palette.Text, .15f)
            fun cloud(x: Float, y: Float, length: Float) {
                drawRect(mist, Offset(x, y), Size(length, 9f))
                drawRect(mist, Offset(x + length * .26f, y - 8f), Size(length * .42f, 8f))
            }
            cloud(-185f, -77f, 73f)
            cloud(107f, -85f, 80f)
            cloud(-46f, -142f, 44f)
            val path = Path()
            fun block(x: Float, y: Float, w: Float, h: Float, color: Color) {
                val d = w / 2f
                fun face(a: Float, b: Float, c: Float, e: Float, tone: Color) {
                    path.reset()
                    path.moveTo(x, y + d)
                    path.lineTo(x + a, y + b)
                    path.lineTo(x + a + c, y + b + e - d)
                    path.lineTo(x + c, y + e)
                    path.close()
                    drawPath(path, tone)
                }
                face(-w, 0f, 0f, h + d, lerp(color, Color.Black, .23f))
                face(w, 0f, 0f, h + d, lerp(color, Color.Black, .42f))
                face(-w, 0f, w, 0f, color)
            }
            fun pine(x: Float, y: Float, height: Float) {
                block(x, y - height, 5f, height, Color(0xFF946047))
                val leaves = lerp(Color(0xFF1C695B), meadow, .24f)
                block(x, y - height - 4f, 26f, 16f, leaves)
                block(x, y - height - 20f, 19f, 18f, lerp(leaves, meadow, .28f))
                block(x, y - height - 34f, 11f, 16f, lerp(leaves, meadow, .58f))
            }
            val river = listOf(5, 5, 5, 4, 4, 4, 5, 5, 5)
            for (i in 0..8) for (j in 0..8) {
                val x = (i - j) * 20f
                val water = i == river[j] || (j > 0 && i == river[j - 1])
                val hill = (4 - i - j / 2).coerceAtLeast(0)
                val y = (i + j - 8) * 10f + 25f - hill * 11f
                val variation = (i * 7 + j * 3) % 5
                val rock = lerp(Color(0xFF686273), Color(0xFFA38D85), variation * .16f)
                block(x, y, 20.3f, 30f + variation * 4f + hill * 11f, rock)
                if (water) {
                    block(x, y - 4f, 20.3f, if (j == 8) 69f else 11f,
                        lerp(Color(0xFF3BA7B8), Color(0xFF90DDE8), variation * .19f))
                } else {
                    block(x, y - 11f, 20.3f, 14f, lerp(meadow, Color(0xFF286756), variation * .064f))
                    when (i to j) {
                        1 to 2, 2 to 6, 7 to 2 -> pine(x, y - 11f, 32f)
                        0 to 3, 2 to 1, 6 to 3, 1 to 6 -> pine(x, y - 11f, 19f)
                        4 to 7, 7 to 5, 3 to 4 -> block(x, y - 20f, 10f, 10f, Color(0xFFCED2D1))
                    }
                }
            }
        }
    }
}
