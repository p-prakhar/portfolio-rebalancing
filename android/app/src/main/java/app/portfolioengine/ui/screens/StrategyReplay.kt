package app.portfolioengine.ui.screens

import app.portfolioengine.ui.components.Mission
import app.portfolioengine.ui.components.MissionButton
import app.portfolioengine.model.Quest
import app.portfolioengine.model.Sector
import app.portfolioengine.ui.components.NightSky
import app.portfolioengine.ui.components.tint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.engine.EngineResult
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.ReplayData
import app.portfolioengine.model.ReplaySeries
import app.portfolioengine.model.numOrNull
import app.portfolioengine.model.obj
import app.portfolioengine.model.str
import app.portfolioengine.ui.components.AppButton
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.AppTextButton
import app.portfolioengine.ui.components.ChartLegendKey
import app.portfolioengine.ui.components.ChartMarker
import app.portfolioengine.ui.components.ChartSeries
import app.portfolioengine.ui.components.ChartValueRow
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.FeaturePanel
import app.portfolioengine.ui.components.GuideNote
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.SubScreen
import app.portfolioengine.ui.components.TimeSeriesChart
import app.portfolioengine.ui.components.prettyDate
import java.time.LocalDate

@Composable
fun StrategyReplayScreen(vm: MainViewModel, onBack: () -> Unit, open: (String, String) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<EngineResult?>(null) }
    LaunchedEffect(attempt) {
        result = null
        result = vm.call("full_report", attempt > 0, false, true, true)
    }
    SubScreen("Time Machine · replay", onBack, actions = { MissionButton(Quest.REPLAY) }) { pad ->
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
    var strategyIndex by rememberSaveable(data.active) { mutableIntStateOf(data.initialStrategy) }
    val strategy = data.strategies.getOrElse(strategyIndex) { data.strategies[data.initialStrategy] }
    var strategiesOpen by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val series = remember(data, strategy, colors.primary, colors.onSurfaceVariant) {
        listOf(
            ChartSeries("Doing nothing", data.baseline.values.map { it?.div(data.initialValue)?.times(100) },
                colors.onSurfaceVariant, dashed = true),
            ChartSeries("Strategy", strategy.values.map { it?.div(data.initialValue)?.times(100) }, colors.primary),
        )
    }
    val markers = remember(data, strategy, colors.tertiary) {
        data.dates.mapIndexedNotNull { index, date ->
            val value = series.last().values[index] ?: return@mapIndexedNotNull null
            when (data.event(strategy, date)) {
                "order" -> ChartMarker(index, value, colors.tertiary, hollow = true)
                "execution" -> ChartMarker(index, value, colors.tertiary)
                else -> null
            }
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
        NightSky(tint = Sector.TIME.tint) {
            Text("FLIGHT RECORDER  /  12 MONTHS", color = Sector.TIME.tint, style = MaterialTheme.typography.labelLarge)
            val finalValue = strategy.values.last()
            val unchanged = data.baseline.values.last()
            Text("${prettyDate(data.dates.first().toString())} – ${prettyDate(data.dates.last().toString())}",
                style = MaterialTheme.typography.labelLarge, color = FeatureMuted)
            if (finalValue != null && unchanged != null) {
                Text(Fmt.signedInr(finalValue - unchanged), style = MaterialTheme.typography.headlineMedium)
                Text("${strategy.name} vs holding, before any tax on a final sale", color = FeatureMuted)
            } else {
                Text("End values unavailable", style = MaterialTheme.typography.titleLarge)
            }
            if (data.shortened) Text("Limited price history shortened this replay.", color = FeatureMuted)
        }
        Muted("Both simulations start with your current holdings and cash.")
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
        Mission(Quest.REPLAY)
        AppButton(onClick = { timeline() }, modifier = Modifier.fillMaxWidth()) { Text("View action timeline") }
        TimeSeriesChart(
            data.days, "Portfolio value index · Start = 100", series, markers,
            markerLegend = {
                ChartLegendKey("Order planned", colors.tertiary, dot = true, hollow = true)
                ChartLegendKey("Trade or tax payment", colors.tertiary, dot = true)
            },
        ) { selected ->
            if (selected != null) {
                val selectedDate = data.dates[selected]
                val event = data.event(strategy, selectedDate)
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
        }
        val lastFill = remember(data, strategy) {
            data.dates.lastOrNull { data.event(strategy, it) == "execution" }
        }
        val lastOrder = remember(data, strategy) {
            data.dates.lastOrNull { data.event(strategy, it) == "order" }
        }
        val point = lastFill ?: lastOrder
        if (point != null) {
            val date = prettyDate(point.toString())
            GuideNote("What happened on $date?",
                if (lastFill != null) "I found a trade or tax payment here. See what changed and compare the gap at that close."
                else "The strategy planned an order here. See which signal triggered the decision.",
                "Open that day") { timeline(point) }
        }
        AppCard {
            ReplayStats(strategy, data.baseline)
        }
        AppTextButton(onClick = { open("record?strategy=${data.strategies.indexOf(strategy)}") }) { Text("Open replay report") }
    }
}

@Composable
private fun ReplayAmount(label: String, value: Double?, signed: Boolean = false) {
    val amount = value?.let { if (signed) Fmt.signedInr(it) else Fmt.inr(it) } ?: "—"
    ChartValueRow(label, amount)
}

@Composable
private fun ReplayStats(strategy: ReplaySeries, baseline: ReplaySeries) {
    fun comparison(key: String): String =
        listOf(strategy, baseline).joinToString(" vs ") { series -> series.summary.numOrNull(key)?.let { Fmt.pct(it) } ?: "—" }
    Text("Full replay results", style = MaterialTheme.typography.titleMedium)
    Muted("Strategy vs doing nothing")
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    ChartValueRow("After tax, if sold at the end", comparison("after_tax"))
    ChartValueRow("Worst fall", comparison("mdd"))
    ReplayAmount("Strategy tax paid", strategy.summary.numOrNull("taxes"))
    ReplayAmount("Strategy fees", strategy.summary.numOrNull("costs"))
}
