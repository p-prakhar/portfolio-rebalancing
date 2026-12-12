package app.portfolioengine.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.engine.EngineResult
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.ReplayData
import app.portfolioengine.model.ReplaySeries
import app.portfolioengine.model.ReplayWindow
import app.portfolioengine.model.nearestReplayClose
import app.portfolioengine.model.numOrNull
import app.portfolioengine.model.obj
import app.portfolioengine.model.str
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.AppTextButton
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.ReplayPlot
import app.portfolioengine.ui.components.SubScreen
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor

private val dateFormat = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val monthFormat = DateTimeFormatter.ofPattern("MMM yyyy", Locale.getDefault())

@Composable
fun StrategyReplayScreen(vm: MainViewModel, onBack: () -> Unit, open: (String, String) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<EngineResult?>(null) }
    LaunchedEffect(attempt) {
        result = null
        result = vm.call("full_report", attempt > 0, false, true, true)
    }
    SubScreen("Strategy replay", onBack) { pad ->
        when (val response = result) {
            is EngineResult.Ok -> {
                val chart = remember(response) { ReplayData.from(response.obj.obj("chart")) }
                val path = response.obj.str("path")
                if (chart == null) {
                    Column(Modifier.padding(pad).padding(16.dp)) {
                        Muted(response.obj.str("replay_issue", "The replay needs two market closes and a positive starting value."))
                        AppTextButton(onClick = { open(path, "record") }) { Text("Open replay report") }
                        AppTextButton(onClick = { attempt++ }) { Text("Refresh prices") }
                    }
                } else {
                    ReplayContent(chart, Modifier.padding(pad)) { fragment -> open(path, fragment) }
                }
            }
            is EngineResult.Err -> Column(Modifier.padding(pad).padding(16.dp)) {
                Text(response.message)
                AppTextButton(onClick = { attempt++ }) { Text("Try again") }
            }
            null -> Column(
                Modifier.fillMaxSize().padding(pad).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator()
                Muted("Replaying strategy decisions and checking their impact.")
            }
        }
    }
}

@Composable
private fun ReplayContent(data: ReplayData, modifier: Modifier, open: (String) -> Unit) {
    val bounds = data.bounds
    var start by rememberSaveable(bounds.start, bounds.end) { mutableDoubleStateOf(bounds.start) }
    var end by rememberSaveable(bounds.start, bounds.end) { mutableDoubleStateOf(bounds.end) }
    var monthId by rememberSaveable(bounds.start, bounds.end) { mutableStateOf<String?>(null) }
    var strategyIndex by rememberSaveable(data.active) { mutableIntStateOf(data.initialStrategy) }
    val strategy = data.strategies.getOrElse(strategyIndex) { data.strategies[data.initialStrategy] }
    var close by rememberSaveable(bounds.start, bounds.end) { mutableIntStateOf(data.days.lastIndex) }
    var strategiesOpen by remember { mutableStateOf(false) }
    var monthsOpen by remember { mutableStateOf(false) }
    val window = ReplayWindow(start, end)
    val selected = close.takeIf { it in data.days.indices && data.days[it] >= start && data.days[it] <= end }
    val selectedDate = selected?.let { data.dates[it] }
    val event = selectedDate?.let { data.event(strategy, it) }.orEmpty()
    val colors = MaterialTheme.colorScheme

    fun setWindow(next: ReplayWindow, focus: Double) {
        start = next.start
        end = next.end
        if (data.days.getOrNull(close)?.toDouble()?.let { it in start..end } != true) {
            close = nearestReplayClose(data.days, next, focus) ?: -1
        }
    }
    fun step(delta: Int) {
        val nearest = nearestReplayClose(data.days, window, .5)
            ?: nearestReplayClose(data.days, bounds, (start - bounds.start) / bounds.span)
            ?: 0
        val target = selected?.plus(delta) ?: nearest
        close = target.coerceIn(data.days.indices)
        val day = data.days[close].toDouble()
        if (day !in start..end) {
            monthId = null
            setWindow(bounds.fit(day - window.span / 2, window.span), .5)
        }
    }
    fun timeline(date: LocalDate? = null) {
        val index = data.strategies.indexOf(strategy)
        open("record?strategy=$index&timeline=${date?.toString().orEmpty()}")
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("12-month strategy replay", style = MaterialTheme.typography.titleLarge)
        Muted("Both scenarios start with your current holdings and cash.")
        if (data.shortened) Muted("Available price history shortened this replay.")
        Box {
            OutlinedButton(onClick = { strategiesOpen = true }, modifier = Modifier.fillMaxWidth()) {
                Text(strategy.name + if (strategy.name == data.active) " (in use)" else "")
            }
            DropdownMenu(expanded = strategiesOpen, onDismissRequest = { strategiesOpen = false }) {
                data.strategies.forEachIndexed { index, series ->
                    DropdownMenuItem(
                        text = { Text(series.name + if (series.name == data.active) " (in use)" else "") },
                        onClick = {
                            strategyIndex = index
                            strategiesOpen = false
                        },
                    )
                }
            }
        }
        AppCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = window == bounds && monthId == null,
                    onClick = {
                        monthId = null
                        setWindow(bounds, 1.0)
                    },
                    label = { Text("Full range") },
                )
                Box {
                    FilterChip(
                        selected = monthId != null,
                        onClick = { monthsOpen = true },
                        label = { Text(monthId?.let { YearMonth.parse(it).format(monthFormat) } ?: "Choose month") },
                    )
                    DropdownMenu(expanded = monthsOpen, onDismissRequest = { monthsOpen = false }) {
                        data.months.asReversed().forEach { month ->
                            DropdownMenuItem(
                                text = { Text(month.format(monthFormat)) },
                                onClick = {
                                    monthId = month.toString()
                                    setWindow(bounds.month(month), 1.0)
                                    monthsOpen = false
                                },
                            )
                        }
                    }
                }
            }
            val firstDay = LocalDate.ofEpochDay(ceil(start).toLong())
            val lastDay = LocalDate.ofEpochDay(floor(end).toLong())
            Muted("${firstDay.format(dateFormat)} – ${lastDay.format(dateFormat)}")
            Muted("Portfolio value index · Start = 100", Modifier.padding(top = 4.dp))
            ReplayPlot(
                data = data, strategy = strategy, window = window, selected = selected,
                onSelect = { fraction -> close = nearestReplayClose(data.days, ReplayWindow(start, end), fraction) ?: -1 },
                onTransform = { oldFocus, focus, scale ->
                    val current = ReplayWindow(start, end)
                    val next = bounds.zoom(current, oldFocus, focus, scale)
                    if (oldFocus != focus || scale != 1.0) {
                        monthId = null
                        setWindow(next, focus)
                    }
                },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LegendKey("Strategy", colors.primary)
                LegendKey("Doing nothing", colors.onSurfaceVariant, dash = true)
                LegendKey("Order planned", colors.tertiary, dot = true, hollow = true)
                LegendKey("Trade or tax payment", colors.tertiary, dot = true)
            }
            Muted("Pinch to zoom · Two fingers to pan · Drag to select a date", Modifier.padding(top = 8.dp))
        }
        AppCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(selectedDate?.format(dateFormat) ?: "Select a market close", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                IconButton(enabled = selected != 0, onClick = { step(-1) }) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "Previous market close")
                }
                IconButton(enabled = selected != data.days.lastIndex, onClick = { step(1) }) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "Next market close")
                }
            }
            if (selected != null) {
                val activeValue = strategy.values[selected]
                val baseline = data.baseline.values[selected]
                ReplayAmount("Strategy", activeValue)
                ReplayAmount("Doing nothing", baseline)
                ReplayAmount("Cumulative gap", if (activeValue != null && baseline != null) activeValue - baseline else null, signed = true)
                if (event.isNotEmpty()) {
                    val description = when (event) {
                        "execution" -> "Trade or tax payment"
                        "order" -> "Order planned"
                        else -> "Strategy review"
                    }
                    AppTextButton(onClick = { timeline(selectedDate) }) { Text("View actions · $description") }
                }
            }
            AppTextButton(onClick = { timeline() }) { Text("View action timeline") }
        }
        AppCard {
            ReplayStats(strategy, data.baseline)
        }
        AppTextButton(onClick = { open("record?strategy=${data.strategies.indexOf(strategy)}") }) { Text("Open replay report") }
    }
}

@Composable
private fun LegendKey(label: String, color: Color, dash: Boolean = false, dot: Boolean = false, hollow: Boolean = false) {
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
private fun ReplayAmount(label: String, value: Double?, signed: Boolean = false) {
    val amount = value?.let { if (signed) Fmt.signedInr(it) else Fmt.inr(it) } ?: "—"
    ReplayFigure(label, amount)
}

@Composable
private fun ReplayFigure(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Muted(label, Modifier.weight(1f).padding(end = 8.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun ReplayStats(strategy: ReplaySeries, baseline: ReplaySeries) {
    fun comparison(key: String): String =
        listOf(strategy, baseline).joinToString(" vs ") { series -> series.summary.numOrNull(key)?.let { Fmt.pct(it) } ?: "—" }
    Text("Full replay results", style = MaterialTheme.typography.titleMedium)
    Muted("Strategy vs doing nothing")
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    ReplayFigure("After tax, if sold at the end", comparison("after_tax"))
    ReplayFigure("Worst fall", comparison("mdd"))
    ReplayAmount("Strategy tax paid", strategy.summary.numOrNull("taxes"))
    ReplayAmount("Strategy fees", strategy.summary.numOrNull("costs"))
}
