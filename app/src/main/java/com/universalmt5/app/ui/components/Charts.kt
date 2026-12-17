package com.universalmt5.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.universalmt5.app.data.model.CandleOut
import com.universalmt5.app.domain.ChartMath
import com.universalmt5.app.domain.Formatters
import com.universalmt5.app.ui.theme.UmtColors

/** Smooth equity/price line with a soft gradient fill and a subtle baseline. */
@Composable
fun LineChart(
    values: List<Double>,
    modifier: Modifier = Modifier,
    color: Color = UmtColors.Brand,
    lineWidth: Float = 2.5f,
    fill: Boolean = true,
    showBaseline: Boolean = true,
) {
    val gridColor = UmtColors.Border.copy(alpha = 0.6f)
    Canvas(modifier.fillMaxWidth().height(140.dp)) {
        if (values.size < 2) return@Canvas
        val (min, max) = ChartMath.minMax(values) { it }
        val scale = ChartMath.niceScale(min, max, 4)
        val stepX = size.width / (values.size - 1)
        val minY = 6f
        val maxY = size.height - 6f
        fun y(v: Double): Float = maxY - (scale.fraction(v) * (maxY - minY))

        // horizontal grid lines at nice ticks
        scale.ticks.forEach { t ->
            val yy = y(t)
            drawLine(gridColor, Offset(0f, yy), Offset(size.width, yy), strokeWidth = 1f)
        }
        val points = values.mapIndexed { i, v -> Offset(i * stepX, y(v)) }
        val path = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (i in 1 until points.size) {
                val prev = points[i - 1]
                val cur = points[i]
                val midX = (prev.x + cur.x) / 2
                cubicTo(midX, prev.y, midX, cur.y, cur.x, cur.y)
            }
        }
        if (fill) {
            val area = Path().apply {
                addPath(path)
                lineTo(points.last().x, size.height)
                lineTo(points.first().x, size.height)
                close()
            }
            drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.02f)), startY = minY, endY = size.height))
        }
        if (showBaseline) drawLine(gridColor.copy(alpha = 0.4f), Offset(0f, y(values.first())), Offset(size.width, y(values.first())), strokeWidth = 1f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 8f)))
        drawPath(path, color, style = Stroke(width = lineWidth, cap = StrokeCap.Round))
        // endpoint marker
        drawCircle(color, radius = 4f, center = points.last())
        drawCircle(color.copy(alpha = 0.25f), radius = 9f, center = points.last())
    }
}

/** Candlestick chart for EA-streamed candles with right-edge price labels. */
@Composable
fun CandleChart(candles: List<CandleOut>, modifier: Modifier = Modifier, digits: Int = 5) {
    val up = UmtColors.Profit
    val textMeasurer = rememberTextMeasurer()
    val down = UmtColors.Loss
    val grid = UmtColors.Border.copy(alpha = 0.5f)
    val labelColor = UmtColors.TextMuted
    Column(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(200.dp)) {
            if (candles.isEmpty()) return@Canvas
            var min = Double.MAX_VALUE
            var max = -Double.MAX_VALUE
            candles.forEach { if (it.low < min) min = it.low; if (it.high > max) max = it.high }
            val scale = ChartMath.niceScale(min, max, 5)
            val labelW = 58f
            val chartW = size.width - labelW
            val slot = chartW / candles.size
            val bodyW = (slot * 0.62f).coerceAtLeast(1.5f)
            val minY = 6f
            val maxY = size.height - 6f
            fun y(v: Double): Float = maxY - (scale.fraction(v) * (maxY - minY))

            scale.ticks.forEach { t ->
                val yy = y(t)
                drawLine(grid, Offset(0f, yy), Offset(chartW, yy), strokeWidth = 1f)
                drawText(textMeasurer, Formatters.price(t, digits), topLeft = Offset(chartW + 6f, yy - 7f), style = TextStyle(color = labelColor, fontSize = 10.sp))
            }
            candles.forEachIndexed { i, c ->
                val x = slot * i + slot / 2
                val color = if (c.close >= c.open) up else down
                drawLine(color, Offset(x, y(c.high)), Offset(x, y(c.low)), strokeWidth = 1.2f)
                val top = y(maxOf(c.open, c.close))
                val bottom = y(minOf(c.open, c.close))
                drawRect(color, Offset(x - bodyW / 2, top), Size(bodyW, (bottom - top).coerceAtLeast(1f)))
            }
            if (candles.size > 1) {
                val last = candles.last()
                val yy = y(last.close)
                val c = if (last.close >= last.open) up else down
                clipRect(0f, 0f, chartW, size.height) {
                    drawLine(c.copy(alpha = 0.7f), Offset(0f, yy), Offset(chartW, yy), strokeWidth = 1f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(4f, 6f)))
                }
                drawRect(c, Offset(chartW, yy - 9f), Size(labelW, 18f))
                drawText(textMeasurer, Formatters.price(last.close, digits), topLeft = Offset(chartW + 6f, yy - 7f), style = TextStyle(color = Color.White, fontSize = 10.sp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
            val first = candles.firstOrNull()
            val last = candles.lastOrNull()
            Text(first?.let { java.time.Instant.ofEpochSecond(it.time).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM HH:mm")) } ?: "", style = MaterialTheme.typography.labelSmall, color = labelColor)
            Text(last?.let { java.time.Instant.ofEpochSecond(it.time).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM HH:mm")) } ?: "", style = MaterialTheme.typography.labelSmall, color = labelColor)
        }
    }
}
