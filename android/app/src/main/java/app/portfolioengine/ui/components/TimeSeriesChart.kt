package app.portfolioengine.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import kotlin.math.abs

internal data class ChartSeries(
    val name: String,
    val values: List<Double?>,
    val color: Color,
    val dashed: Boolean = false,
)

internal data class ChartMarker(
    val index: Int,
    val value: Double,
    val color: Color,
    val label: String = "",
    val hollow: Boolean = false,
    val action: Int? = null,
)

@Composable
internal fun TimeSeriesChart(
    days: List<Long>,
    label: String,
    series: List<ChartSeries>,
    markers: List<ChartMarker> = emptyList(),
    initialSelection: Int = days.lastIndex,
    markerLegend: @Composable () -> Unit = {},
    inspect: @Composable (Int?) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant, fontSize = 11.sp)
    val axisFormat = remember { NumberFormat.getNumberInstance() }
    TimeChart(
        days = days, label = label, leftInset = 48.dp, height = 252.dp, initialSelection = initialSelection,
        legend = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                series.forEach { ChartLegendKey(it.name, it.color, dash = it.dashed) }
                markerLegend()
            }
        },
        inspect = inspect,
    ) { area, selected ->
        val window = area.window
        val first = (days.indexOfFirst { it >= window.start } - 1).coerceAtLeast(0)
        val last = (days.indexOfLast { it <= window.end } + 1).coerceAtMost(days.lastIndex)
        val plotIndices = first..last
        val visible = plotIndices.filter { area.contains(days[it]) }
        val scaleIndices = visible.ifEmpty { plotIndices.toList() }
        val values = series.flatMap { line -> scaleIndices.mapNotNull { line.values[it] } }
        val min = values.minOrNull() ?: 0.0
        val max = values.maxOrNull() ?: 1.0
        val margin = if (max > min) (max - min) * .08 else maxOf(abs(min) * .001, .01)
        val lo = min - margin
        val hi = max + margin
        fun y(value: Double) = area.bottom - ((value - lo) / (hi - lo) * (area.bottom - area.top)).toFloat()

        axisFormat.maximumFractionDigits = when {
            hi - lo < 1 -> 2
            hi - lo < 8 -> 1
            else -> 0
        }
        for (tick in 0..4) {
            val value = lo + (hi - lo) * tick / 4
            val rowY = y(value)
            drawLine(colors.outlineVariant, Offset(area.left, rowY), Offset(area.right, rowY))
            val layout = measurer.measure(axisFormat.format(value), axisStyle)
            drawText(layout, topLeft = Offset((area.left - layout.size.width - 5.dp.toPx()).coerceAtLeast(0f), rowY - layout.size.height / 2f))
        }

        clipRect(area.left, area.top, area.right, area.bottom) {
            series.forEach { line ->
                val path = Path()
                var hasPrevious = false
                for (i in plotIndices) {
                    val value = line.values[i]
                    if (value == null) {
                        hasPrevious = false
                        continue
                    }
                    val x = area.x(days[i])
                    if (hasPrevious) path.lineTo(x, y(value)) else path.moveTo(x, y(value))
                    hasPrevious = true
                }
                val dash = if (line.dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
                drawPath(path, line.color, style = Stroke(width = if (line.dashed) 1.5.dp.toPx() else 2.25.dp.toPx(), pathEffect = dash))
            }
        }

        markers.forEach { marker ->
            if (area.contains(days[marker.index])) {
                drawCircle(
                    color = marker.color,
                    radius = if (marker.hollow) 3.dp.toPx() else 3.5.dp.toPx(),
                    center = Offset(area.x(days[marker.index]), y(marker.value)),
                    style = if (marker.hollow) Stroke(1.25.dp.toPx()) else Fill,
                )
            }
        }
        if (selected != null) {
            series.forEach { line ->
                line.values[selected]?.let {
                    val center = Offset(area.x(days[selected]), y(it))
                    drawCircle(colors.surfaceContainerLow, 5.dp.toPx(), center)
                    drawCircle(line.color, 3.5.dp.toPx(), center)
                }
            }
        }
    }
}
