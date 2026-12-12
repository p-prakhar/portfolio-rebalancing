package app.portfolioengine.ui.screens

import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.numOrNull
import app.portfolioengine.model.objects
import app.portfolioengine.model.str
import app.portfolioengine.model.strings
import app.portfolioengine.ui.components.AppTextButton
import app.portfolioengine.ui.components.ChartLegendKey
import app.portfolioengine.ui.components.ChartMarker
import app.portfolioengine.ui.components.ChartSeries
import app.portfolioengine.ui.components.ChartValueRow
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.TimeChart
import app.portfolioengine.ui.components.TimeSeriesChart
import java.time.LocalDate
import org.json.JSONObject
import kotlin.math.roundToInt

internal sealed interface ReportChart {
    val title: String

    data class Line(
        override val title: String,
        val days: List<Long>,
        val series: List<ChartSeries>,
        val markers: List<ChartMarker>,
        val initialSelection: Int,
    ) : ReportChart

    data class Maturities(override val title: String, val deposits: List<Deposit>) : ReportChart
    data class Deposit(val label: String, val start: Long, val maturity: Long)

    companion object {
        fun read(data: JSONObject, fallbackColor: Color): ReportChart? {
            val title = data.str("title")
            if (title.isBlank()) return null
            fun epochDay(text: String): Long = LocalDate.parse(text).toEpochDay()
            fun color(json: JSONObject): Color =
                runCatching { Color(AndroidColor.parseColor(json.str("color"))) }.getOrDefault(fallbackColor)

            if (data.str("kind") == "maturities") {
                val deposits = data.objects("deposits").map { item ->
                    Deposit(item.str("label"), epochDay(item.str("start")), epochDay(item.str("maturity")))
                }.filter { it.maturity >= it.start }
                return Maturities(title, deposits).takeIf { deposits.isNotEmpty() }
            }
            if (data.str("kind") != "line") return null
            val days = data.strings("dates").map(::epochDay)
            if (days.size < 2 || !days.zipWithNext().all { (a, b) -> a < b }) return null
            val series = data.objects("series").mapNotNull { line ->
                val values = line.optJSONArray("vals") ?: return@mapNotNull null
                if (values.length() != days.size) return@mapNotNull null
                ChartSeries(line.str("name"), List(days.size) { values.optDouble(it).takeIf(Double::isFinite) },
                    color(line), dashed = line.str("dash").isNotBlank())
            }
            if (series.isEmpty()) return null
            val markers = data.objects("markers").mapNotNull { marker ->
                val index = marker.optInt("i", -1)
                val value = marker.numOrNull("y")?.takeIf(Double::isFinite)
                if (index !in days.indices || value == null) return@mapNotNull null
                val action = marker.optInt("action", -1).takeIf { it >= 0 }
                ChartMarker(index, value, color(marker), marker.str("text"), action = action)
            }
            val initialSelection = data.optInt("initialSelection", days.lastIndex).coerceIn(days.indices)
            return Line(title, days, series, markers, initialSelection)
        }
    }
}

@Composable
internal fun ReportChartContent(chart: ReportChart, action: (Int) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (chart) {
            is ReportChart.Line -> TimeSeriesChart(
                chart.days, chart.title, chart.series, chart.markers, initialSelection = chart.initialSelection,
            ) { selected ->
                if (selected != null) {
                    chart.series.forEach { line ->
                        ChartValueRow(line.name, line.values[selected]?.let(Fmt::price) ?: "—")
                    }
                    chart.markers.filter { it.index == selected }.forEach { marker ->
                        val index = marker.action
                        if (index == null) Muted(marker.label)
                        else AppTextButton(onClick = { action(index) }) { Text(marker.label) }
                    }
                }
            }
            is ReportChart.Maturities -> MaturityTimeline(chart)
        }
    }
}

@Composable
private fun MaturityTimeline(chart: ReportChart.Maturities) {
    val deposits = chart.deposits
    val today = remember { LocalDate.now().toEpochDay() }
    val days = remember(deposits) {
        val start = deposits.minOf { it.start }
        val end = maxOf(start + 1, deposits.maxOf { it.maturity })
        // Index the calendar without allocating one object per date.
        object : AbstractList<Long>() {
            override val size = (end - start + 1).toInt()
            override fun get(index: Int): Long {
                if (index !in indices) throw IndexOutOfBoundsException(index.toString())
                return start + index
            }
        }
    }
    val colors = MaterialTheme.colorScheme
    val labelStyle: TextStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurface)
    val measurer = rememberTextMeasurer()
    val rowHeight = 30.dp
    TimeChart(
        days, chart.title, leftInset = 92.dp, height = maxOf(105.dp, rowHeight * deposits.size + 43.dp),
        initialSelection = (today.coerceIn(days.first(), days.last()) - days.first()).toInt(),
        legend = {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ChartLegendKey("Elapsed", colors.primary)
                ChartLegendKey("Until maturity", colors.surfaceVariant)
            }
        },
        inspect = { selected ->
            selected?.let {
                val day = days[it]
                val maturities = deposits.filter { it.maturity == day }
                val active = deposits.filter { day >= it.start && day < it.maturity }
                if (maturities.isEmpty() && active.isEmpty()) Muted("No deposits active or maturing on this date.")
                maturities.forEach { deposit -> ChartValueRow(deposit.label, "Matures") }
                active.forEach { deposit -> ChartValueRow(deposit.label, "Active") }
            }
        },
    ) { area, _ ->
        val row = rowHeight.toPx()
        deposits.forEachIndexed { index, deposit ->
            val y = area.top + index * row + row / 2
            val maxLabel = (area.left - 8.dp.toPx()).roundToInt().coerceAtLeast(1)
            val layout = measurer.measure(deposit.label, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                constraints = Constraints(maxWidth = maxLabel))
            drawText(layout, topLeft = Offset(0f, y - layout.size.height / 2f))

            if (deposit.start <= area.window.end && deposit.maturity >= area.window.start) {
                val start = area.x(deposit.start).coerceIn(area.left, area.right)
                val finish = area.x(deposit.maturity).coerceIn(start, area.right)
                val elapsed = area.x(today).coerceIn(start, finish)
                val top = y - 5.dp.toPx()
                val halfWidth = 2.dp.toPx()
                val radius = CornerRadius(halfWidth)
                clipRect(area.left, area.top, area.right, area.bottom) {
                    drawRoundRect(colors.surfaceVariant, Offset(start, top), Size(maxOf(halfWidth, finish - start), 10.dp.toPx()), radius)
                    if (elapsed > start) {
                        drawRoundRect(colors.primary, Offset(start, top), Size(elapsed - start, 10.dp.toPx()), radius)
                    }
                }
            }
        }
        if (area.contains(today)) {
            val x = area.x(today)
            drawLine(colors.primary, Offset(x, area.top), Offset(x, area.bottom),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        }
    }
}
