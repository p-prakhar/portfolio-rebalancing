package app.portfolioengine.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.portfolioengine.model.ReplayData
import app.portfolioengine.model.ReplaySeries
import app.portfolioengine.model.ReplayWindow
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val axisInset = 38.dp
private val endInset = 10.dp
private val closeLabel = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val monthLabel = DateTimeFormatter.ofPattern("MMM yy", Locale.getDefault())

internal enum class ReplayMarker { ORDER, EXECUTION }

@Composable
internal fun ReplayPlot(
    data: ReplayData,
    strategy: ReplaySeries,
    window: ReplayWindow,
    selected: Int?,
    onSelect: (Double) -> Unit,
    onTransform: (Double, Double, Double) -> Unit,
) {
    val select by rememberUpdatedState(onSelect)
    val transform by rememberUpdatedState(onTransform)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant, fontSize = 11.sp)
    val markers = remember(data, strategy) {
        data.dates.map { date ->
            when (data.event(strategy, date)) {
                "execution" -> ReplayMarker.EXECUTION
                "order" -> ReplayMarker.ORDER
                else -> null
            }
        }
    }

    Canvas(
        Modifier.fillMaxWidth().height(252.dp)
            .semantics { contentDescription = "Replay chart. Pinch to zoom, pan with two fingers, or drag horizontally to select a close." }
            .pointerInput(data) {
                val left = axisInset.toPx()
                fun fraction(x: Float) = ((x - left) / (size.width - left - endInset.toPx()).coerceAtLeast(1f))
                    .toDouble().coerceIn(0.0, 1.0)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var scrubbing = false
                    var pinching = false
                    do {
                        val event = awaitPointerEvent()
                        val first = event.changes.firstOrNull { it.id == down.id }
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            pinching = true
                            val oldCenter = event.calculateCentroid(useCurrent = false)
                            val newCenter = event.calculateCentroid()
                            if (oldCenter.x.isFinite() && newCenter.x.isFinite()) {
                                transform(fraction(oldCenter.x), fraction(newCenter.x), event.calculateZoom().toDouble())
                            }
                            event.changes.forEach { it.consume() }
                        } else if (!pinching && first != null) {
                            if (first.isConsumed && !scrubbing) break
                            val displacement = first.position - down.position
                            if (!scrubbing && abs(displacement.y) > viewConfiguration.touchSlop &&
                                abs(displacement.y) >= abs(displacement.x)) break
                            if (abs(displacement.x) > viewConfiguration.touchSlop) scrubbing = true
                            if (scrubbing || !first.pressed) {
                                select(fraction(first.position.x))
                                first.consume()
                            }
                        } else if (pinching) {
                            event.changes.forEach { it.consume() }
                        }
                    } while (pressed > 0)
                }
            },
    ) {
        val left = axisInset.toPx()
        val right = (size.width - endInset.toPx()).coerceAtLeast(left + 1f)
        val top = 10.dp.toPx()
        val bottom = size.height - 27.dp.toPx()
        val width = right - left
        fun x(day: Long): Float = if (window.span == 0.0) (left + right) / 2 else
            left + ((day - window.start) / window.span * width).toFloat()

        val first = data.days.indexOfFirst { it >= window.start }.let { (it - 1).coerceAtLeast(0) }
        val last = data.days.indexOfLast { it <= window.end }.let { (it + 1).coerceAtMost(data.days.lastIndex) }
        val plotIndices = first..last
        val visible = plotIndices.filter { x(data.days[it]) in left..right }
        val series = listOf(data.baseline, strategy)
        val scaleIndices = visible.ifEmpty { plotIndices.toList() }
        val values = series.flatMap { line -> scaleIndices.mapNotNull { line.values[it] } }
        val min = values.minOrNull() ?: data.initialValue
        val max = values.maxOrNull() ?: data.initialValue
        val margin = maxOf((max - min) * .08, abs(data.initialValue) * .001)
        val lo = min - margin
        val hi = max + margin
        fun y(value: Double) = bottom - ((value - lo) / (hi - lo) * (bottom - top)).toFloat()
        fun asIndex(value: Double) = value / data.initialValue * 100

        for (tick in 0..4) {
            val value = lo + (hi - lo) * tick / 4
            val rowY = y(value)
            drawLine(colors.outlineVariant, Offset(left, rowY), Offset(right, rowY))
            val text = if (asIndex(hi - lo) < 8) "%.1f" else "%.0f"
            val layout = measurer.measure(String.format(Locale.getDefault(), text, asIndex(value)), axisStyle)
            drawText(layout, topLeft = Offset((left - layout.size.width - 5.dp.toPx()).coerceAtLeast(0f), rowY - layout.size.height / 2f))
        }

        val tickCount = (width / 62.dp.toPx()).toInt().coerceIn(2, 5)
        val tickFractions = if (window.span < 2) listOf(.5) else (0 until tickCount).map { it.toDouble() / (tickCount - 1) }
        val formatter = if (window.span > 100) monthLabel else closeLabel
        tickFractions.forEach { fraction ->
            val tick = (window.start + window.span * fraction).roundToLong()
            val layout = measurer.measure(LocalDate.ofEpochDay(tick).format(formatter), axisStyle)
            val textX = (left + width * fraction - layout.size.width / 2).toFloat()
                .coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
            drawText(layout, topLeft = Offset(textX, bottom + 6.dp.toPx()))
        }

        clipRect(left, top, right, bottom) {
            series.forEachIndexed { index, line ->
                val path = Path()
                var hasPrevious = false
                for (i in plotIndices) {
                    val value = line.values[i]
                    if (value == null) {
                        hasPrevious = false
                        continue
                    }
                    val px = x(data.days[i])
                    val py = y(value)
                    if (hasPrevious) path.lineTo(px, py) else path.moveTo(px, py)
                    hasPrevious = true
                }
                val dash = if (index == 0) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
                drawPath(path, if (index == 0) colors.onSurfaceVariant else colors.primary,
                    style = Stroke(width = if (index == 0) 1.5.dp.toPx() else 2.25.dp.toPx(), pathEffect = dash))
            }
        }

        visible.forEach { i ->
            val marker = markers[i] ?: return@forEach
            val value = strategy.values[i] ?: return@forEach
            val center = Offset(x(data.days[i]), y(value))
            drawCircle(
                color = colors.tertiary,
                radius = if (marker == ReplayMarker.EXECUTION) 3.5.dp.toPx() else 3.dp.toPx(),
                center = center,
                style = if (marker == ReplayMarker.ORDER) Stroke(1.25.dp.toPx()) else Fill,
            )
        }
        if (selected != null && selected in visible) {
            val px = x(data.days[selected])
            drawLine(colors.onSurface, Offset(px, top), Offset(px, bottom), strokeWidth = 1.dp.toPx())
            fun cursorDot(value: Double?, color: Color) {
                if (value == null) return
                val center = Offset(px, y(value))
                drawCircle(colors.surfaceContainerLow, 5.dp.toPx(), center)
                drawCircle(color, 3.5.dp.toPx(), center)
            }
            cursorDot(data.baseline.values[selected], colors.onSurfaceVariant)
            cursorDot(strategy.values[selected], colors.primary)
        }
    }
}
