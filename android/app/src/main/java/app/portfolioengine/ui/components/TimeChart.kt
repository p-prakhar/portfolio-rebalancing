package app.portfolioengine.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.portfolioengine.model.TimeWindow
import app.portfolioengine.model.nearestChartDate
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToLong

private val dateLabel = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val monthLabel = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
private val shortMonth = DateTimeFormatter.ofPattern("MMM yy", Locale.getDefault())
private val endInset = 10.dp

@Composable
internal fun TimeChart(
    days: List<Long>,
    label: String,
    leftInset: Dp,
    height: Dp,
    initialSelection: Int = days.lastIndex,
    legend: @Composable () -> Unit,
    inspect: @Composable (Int?) -> Unit,
    plot: DrawScope.(TimePlotBounds, Int?) -> Unit,
) {
    val bounds = remember(days) { TimeWindow(days.first().toDouble(), days.last().toDouble()) }
    val months = remember(days) {
        buildList {
            var nextMonth = days.first()
            for (day in days) {
                if (day < nextMonth) continue
                val month = YearMonth.from(LocalDate.ofEpochDay(day))
                add(month)
                nextMonth = month.atEndOfMonth().toEpochDay() + 1
            }
        }.asReversed()
    }
    var start by rememberSaveable(bounds.start, bounds.end) { mutableDoubleStateOf(bounds.start) }
    var end by rememberSaveable(bounds.start, bounds.end) { mutableDoubleStateOf(bounds.end) }
    var month by rememberSaveable(bounds.start, bounds.end) { mutableStateOf<String?>(null) }
    var close by rememberSaveable(bounds.start, bounds.end) { mutableIntStateOf(initialSelection) }
    var monthsOpen by remember { mutableStateOf(false) }
    val window = TimeWindow(start, end)
    val selected = close.takeIf { i -> days.getOrNull(i)?.toDouble()?.let { it in start..end } == true }
    val selectedDay = selected?.let { days[it] }

    fun setWindow(next: TimeWindow, focus: Double) {
        start = next.start
        end = next.end
        if (days.getOrNull(close)?.toDouble()?.let { it in start..end } != true) {
            close = nearestChartDate(days, next, focus) ?: -1
        }
    }
    fun step(delta: Int) {
        val target = selected?.plus(delta)
            ?: nearestChartDate(days, window, .5)
            ?: nearestChartDate(days, bounds, (start - bounds.start) / bounds.span)
            ?: 0
        close = target.coerceIn(days.indices)
        val day = days[close].toDouble()
        if (day !in start..end) {
            month = null
            setWindow(bounds.fit(day - window.span / 2, window.span), .5)
        }
    }

    AppCard {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = window == bounds && month == null,
                onClick = {
                    month = null
                    setWindow(bounds, 1.0)
                },
                label = { Text("Full range") },
            )
            Box {
                FilterChip(
                    selected = month != null,
                    onClick = { monthsOpen = true },
                    label = { Text(month?.let { YearMonth.parse(it).format(monthLabel) } ?: "Choose month") },
                )
                DropdownMenu(expanded = monthsOpen, onDismissRequest = { monthsOpen = false }) {
                    months.forEach { chosen ->
                        DropdownMenuItem(
                            text = { Text(chosen.format(monthLabel)) },
                            onClick = {
                                month = chosen.toString()
                                setWindow(bounds.month(chosen), 1.0)
                                monthsOpen = false
                            },
                        )
                    }
                }
            }
        }
        val first = LocalDate.ofEpochDay(ceil(start).toLong())
        val last = LocalDate.ofEpochDay(floor(end).toLong())
        Muted("${first.format(dateLabel)} – ${last.format(dateLabel)}")
        Muted(label, Modifier.padding(top = 4.dp))
        TimePlot(
            window, leftInset, height, selectedDay, label,
            select = { fraction -> close = nearestChartDate(days, TimeWindow(start, end), fraction) ?: -1 },
            transform = { oldFocus, focus, scale ->
                val current = TimeWindow(start, end)
                val next = bounds.zoom(current, oldFocus, focus, scale)
                if (next != current) {
                    month = null
                    setWindow(next, focus)
                }
            },
        ) { area -> plot(area, selected) }
        legend()
        Muted("Pinch to zoom · Two fingers to pan · Drag to select a date", Modifier.padding(top = 8.dp))
    }
    AppCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                selectedDay?.let { LocalDate.ofEpochDay(it).format(dateLabel) } ?: "Select a date",
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            IconButton(enabled = selected != 0, onClick = { step(-1) }) {
                Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous date")
            }
            IconButton(enabled = selected != days.lastIndex, onClick = { step(1) }) {
                Icon(Icons.Filled.ChevronRight, contentDescription = "Next date")
            }
        }
        inspect(selected)
    }
}

internal data class TimePlotBounds(
    val window: TimeWindow,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    fun x(day: Long): Float = if (window.span == 0.0) (left + right) / 2 else
        left + ((day - window.start) / window.span * width).toFloat()
    fun contains(day: Long): Boolean = day.toDouble() in window.start..window.end
}

@Composable
private fun TimePlot(
    window: TimeWindow,
    inset: Dp,
    height: Dp,
    selected: Long?,
    label: String,
    select: (Double) -> Unit,
    transform: (Double, Double, Double) -> Unit,
    draw: DrawScope.(TimePlotBounds) -> Unit,
) {
    val onSelect by rememberUpdatedState(select)
    val onTransform by rememberUpdatedState(transform)
    val color = MaterialTheme.colorScheme.onSurface
    val textStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
    val measurer = rememberTextMeasurer()

    Canvas(
        Modifier.fillMaxWidth().height(height)
            .semantics { contentDescription = "$label. Pinch to zoom, pan with two fingers, or drag horizontally to select a date." }
            .pointerInput(inset) {
                val left = inset.toPx()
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
                                onTransform(fraction(oldCenter.x), fraction(newCenter.x), event.calculateZoom().toDouble())
                            }
                            event.changes.forEach { it.consume() }
                        } else if (!pinching && first != null) {
                            if (first.isConsumed && !scrubbing) break
                            val displacement = first.position - down.position
                            if (!scrubbing && abs(displacement.y) > viewConfiguration.touchSlop &&
                                abs(displacement.y) >= abs(displacement.x)) break
                            if (abs(displacement.x) > viewConfiguration.touchSlop) scrubbing = true
                            if (scrubbing || !first.pressed) {
                                onSelect(fraction(first.position.x))
                                first.consume()
                            }
                        } else if (pinching) {
                            event.changes.forEach { it.consume() }
                        }
                    } while (pressed > 0)
                }
            },
    ) {
        val left = inset.toPx()
        val right = (size.width - endInset.toPx()).coerceAtLeast(left + 1f)
        val area = TimePlotBounds(window, left, 10.dp.toPx(), right, size.height - 27.dp.toPx())
        draw(area)

        if (selected != null) {
            val x = area.x(selected)
            drawLine(color, Offset(x, area.top), Offset(x, area.bottom), strokeWidth = 1.dp.toPx())
        }
        val tickCount = (area.width / 62.dp.toPx()).toInt().coerceIn(2, 5)
        val tickFractions = if (window.span < 2) listOf(.5) else (0 until tickCount).map { it.toDouble() / (tickCount - 1) }
        val formatter = if (window.span > 100) shortMonth else shortDay
        tickFractions.forEach { fraction ->
            val tick = (window.start + window.span * fraction).roundToLong()
            val layout = measurer.measure(LocalDate.ofEpochDay(tick).format(formatter), textStyle)
            val textX = (left + area.width * fraction - layout.size.width / 2).toFloat()
                .coerceIn(0f, (size.width - layout.size.width).coerceAtLeast(0f))
            drawText(layout, topLeft = Offset(textX, area.bottom + 6.dp.toPx()))
        }
    }
}

@Composable
internal fun ChartLegendKey(label: String, color: Color, dash: Boolean = false, dot: Boolean = false, hollow: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(14.dp, 10.dp)) {
            if (dot) {
                if (hollow) drawCircle(color, radius = 3.dp.toPx(), style = Stroke(1.25.dp.toPx()))
                else drawCircle(color, radius = 3.dp.toPx())
            } else {
                val effect = if (dash) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
                drawLine(color, Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx(), pathEffect = effect)
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ChartValueRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Muted(label, Modifier.weight(1f).padding(end = 8.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
