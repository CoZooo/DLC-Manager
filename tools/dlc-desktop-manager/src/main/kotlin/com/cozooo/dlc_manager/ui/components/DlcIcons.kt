package com.cozooo.dlc_manager.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import com.cozooo.dlc_manager.theme.DlcColors

@Composable
fun LocalModeIcon(modifier: Modifier = Modifier.size(58.dp)) {
    Canvas(modifier = modifier) {
        val sx = size.width / 58f
        val sy = size.height / 58f
        scale(sx, sy, pivot = Offset.Zero) {
            drawRoundRect(Color(0xFFEFFAF3), Offset(1f, 1f), Size(56f, 56f), CornerRadius(9f, 9f))
            drawRoundRect(Color(0xFFC7E4D2), Offset(1.5f, 1.5f), Size(55f, 55f), CornerRadius(9f, 9f), style = Stroke(1.2f))
            drawRoundRect(Color(0xFFDFF4E7), Offset(13f, 15f), Size(32f, 24f), CornerRadius(3.5f, 3.5f))
            drawRoundRect(Color(0xFF249663), Offset(13f, 15f), Size(32f, 24f), CornerRadius(3.5f, 3.5f), style = Stroke(2.2f))
            drawLine(Color(0xFF249663), Offset(21f, 43f), Offset(37f, 43f), strokeWidth = 2.2f, cap = StrokeCap.Round)
            drawLine(Color(0xFF249663), Offset(29f, 39f), Offset(29f, 43f), strokeWidth = 2.2f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun ServerModeIcon(modifier: Modifier = Modifier.size(58.dp)) {
    Canvas(modifier = modifier) {
        val sx = size.width / 58f
        val sy = size.height / 58f
        scale(sx, sy, pivot = Offset.Zero) {
            drawRoundRect(Color(0xFFF0F5FF), Offset(1f, 1f), Size(56f, 56f), CornerRadius(9f, 9f))
            drawRoundRect(Color(0xFFCBD8F2), Offset(1.5f, 1.5f), Size(55f, 55f), CornerRadius(9f, 9f), style = Stroke(1.2f))
            for (i in 0 until 3) {
                val y = 15f + i * 11f
                drawRoundRect(Color.White, Offset(14f, y), Size(30f, 8f), CornerRadius(2.5f, 2.5f))
                drawRoundRect(Color(0xFF2D62C7), Offset(14f, y), Size(30f, 8f), CornerRadius(2.5f, 2.5f), style = Stroke(2f))
                drawCircle(Color(0xFF2D62C7), radius = 1.7f, center = Offset(37.7f, y + 4.2f))
            }
        }
    }
}

@Composable
fun AuthorModeIcon(modifier: Modifier = Modifier.size(58.dp)) {
    Canvas(modifier = modifier) {
        val sx = size.width / 58f
        val sy = size.height / 58f
        scale(sx, sy, pivot = Offset.Zero) {
            drawRoundRect(Color(0xFFFFF7ED), Offset(1f, 1f), Size(56f, 56f), CornerRadius(9f, 9f))
            drawRoundRect(Color(0xFFEAD5BD), Offset(1.5f, 1.5f), Size(55f, 55f), CornerRadius(9f, 9f), style = Stroke(1.2f))
            val stroke = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawRoundRect(Color(0xFFB86B00), Offset(15f, 12f), Size(25f, 34f), CornerRadius(2f, 2f), style = stroke)
            drawLine(Color(0xFFB86B00), Offset(21f, 21f), Offset(33f, 21f), strokeWidth = 2.2f, cap = StrokeCap.Round)
            drawLine(Color(0xFFB86B00), Offset(21f, 28f), Offset(31f, 28f), strokeWidth = 2.2f, cap = StrokeCap.Round)
            drawLine(Color(0xFFB86B00), Offset(29f, 40f), Offset(43f, 26f), strokeWidth = 2.2f, cap = StrokeCap.Round)
            drawLine(Color(0xFFB86B00), Offset(29f, 40f), Offset(34f, 39f), strokeWidth = 2.2f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun GearIcon(modifier: Modifier = Modifier.size(18.dp), color: Color = Color(0xFF0F172A)) {
    Canvas(modifier = modifier) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val path = Path().apply {
                moveTo(12f, 2f)
                cubicTo(13.4f, 2f, 14.3f, 3f, 14.3f, 4.3f)
                lineTo(14.3f, 5.4f)
                cubicTo(14.3f, 6.1f, 15f, 6.4f, 15.5f, 5.9f)
                lineTo(16.3f, 5.1f)
                cubicTo(17.3f, 4.2f, 18.8f, 4.2f, 19.7f, 5.1f)
                cubicTo(20.6f, 6f, 20.6f, 7.5f, 19.7f, 8.5f)
                lineTo(18.9f, 9.2f)
                cubicTo(18.5f, 9.6f, 18.8f, 10.4f, 19.4f, 10.4f)
                lineTo(20.6f, 10.4f)
                cubicTo(21.9f, 10.4f, 22.9f, 11.3f, 22.9f, 12.6f)
                cubicTo(22.9f, 13.9f, 21.9f, 14.8f, 20.6f, 14.8f)
                lineTo(19.4f, 14.8f)
                cubicTo(18.8f, 14.8f, 18.5f, 15.5f, 18.9f, 16f)
                lineTo(19.7f, 16.7f)
                cubicTo(20.6f, 17.7f, 20.6f, 19.2f, 19.7f, 20.1f)
                cubicTo(18.8f, 21f, 17.3f, 21f, 16.3f, 20.1f)
                lineTo(15.5f, 19.3f)
                cubicTo(15f, 18.9f, 14.3f, 19.2f, 14.3f, 19.8f)
                lineTo(14.3f, 20.9f)
                cubicTo(14.3f, 22.2f, 13.4f, 23.2f, 12f, 23.2f)
                cubicTo(10.6f, 23.2f, 9.7f, 22.2f, 9.7f, 20.9f)
                lineTo(9.7f, 19.8f)
                cubicTo(9.7f, 19.2f, 9f, 18.9f, 8.5f, 19.3f)
                lineTo(7.7f, 20.1f)
                cubicTo(6.7f, 21f, 5.2f, 21f, 4.3f, 20.1f)
                cubicTo(3.4f, 19.2f, 3.4f, 17.7f, 4.3f, 16.7f)
                lineTo(5.1f, 16f)
                cubicTo(5.5f, 15.5f, 5.2f, 14.8f, 4.6f, 14.8f)
                lineTo(3.4f, 14.8f)
                cubicTo(2.1f, 14.8f, 1.1f, 13.9f, 1.1f, 12.6f)
                cubicTo(1.1f, 11.3f, 2.1f, 10.4f, 3.4f, 10.4f)
                lineTo(4.6f, 10.4f)
                cubicTo(5.2f, 10.4f, 5.5f, 9.6f, 5.1f, 9.2f)
                lineTo(4.3f, 8.5f)
                cubicTo(3.4f, 7.5f, 3.4f, 6f, 4.3f, 5.1f)
                cubicTo(5.2f, 4.2f, 6.7f, 4.2f, 7.7f, 5.1f)
                lineTo(8.5f, 5.9f)
                cubicTo(9f, 6.4f, 9.7f, 6.1f, 9.7f, 5.4f)
                lineTo(9.7f, 4.3f)
                cubicTo(9.7f, 3f, 10.6f, 2f, 12f, 2f)
                close()
            }
            val stroke = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            drawPath(path, color = color, style = stroke)
            drawCircle(color = color, radius = 2.8f, center = Offset(12f, 12.6f), style = stroke)
        }
    }
}

@Composable
fun ChevronIcon(modifier: Modifier = Modifier.size(14.dp), color: Color = DlcColors.TextMuted) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.2f, size.height * 0.35f)
            lineTo(size.width * 0.5f, size.height * 0.68f)
            lineTo(size.width * 0.8f, size.height * 0.35f)
        }
        drawPath(path, color = color, style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
fun FolderFileIcon(modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        scale(size.width / 22f, size.height / 22f, pivot = Offset.Zero) {
            val stroke = Stroke(1f)
            drawRoundRect(
                color = Color(0xFFB8D2F8),
                topLeft = Offset(2f, 3.5f),
                size = Size(10f, 5f),
                cornerRadius = CornerRadius(2.5f, 2.5f),
            )
            drawRoundRect(
                color = Color(0xFF5E8FE0),
                topLeft = Offset(2f, 3.5f),
                size = Size(10f, 5f),
                cornerRadius = CornerRadius(2.5f, 2.5f),
                style = stroke,
            )
            drawRoundRect(
                color = Color(0xFF8BB6F4),
                topLeft = Offset(2f, 6.2f),
                size = Size(18f, 13.5f),
                cornerRadius = CornerRadius(3f, 3f),
            )
            drawRoundRect(
                color = Color(0xFF5E8FE0),
                topLeft = Offset(2f, 6.2f),
                size = Size(18f, 13.5f),
                cornerRadius = CornerRadius(3f, 3f),
                style = stroke,
            )
        }
    }
}

@Composable
fun DocumentFileIcon(modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier = modifier) {
        scale(size.width / 22f, size.height / 22f, pivot = Offset.Zero) {
            val stroke = Stroke(1f)
            drawRoundRect(
                color = Color.White,
                topLeft = Offset(3.5f, 2f),
                size = Size(15f, 18f),
                cornerRadius = CornerRadius(3f, 3f),
            )
            drawRoundRect(
                color = Color(0xFF9AA6BA),
                topLeft = Offset(3.5f, 2f),
                size = Size(15f, 18f),
                cornerRadius = CornerRadius(3f, 3f),
                style = stroke,
            )
            val corner = Path().apply {
                moveTo(12.5f, 2f)
                lineTo(12.5f, 8f)
                lineTo(18.5f, 8f)
                close()
            }
            drawPath(corner, color = Color(0xFFE7EDF7))
            drawLine(Color(0xFF9AA6BA), Offset(12.5f, 2f), Offset(12.5f, 8f), strokeWidth = 1f)
            drawLine(Color(0xFF9AA6BA), Offset(12.5f, 8f), Offset(18.5f, 8f), strokeWidth = 1f)
        }
    }
}
