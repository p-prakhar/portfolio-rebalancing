package app.portfolioengine.ui.screens

import app.portfolioengine.ui.components.FlightStrip
import app.portfolioengine.ui.components.Mission
import app.portfolioengine.model.Quest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.UiState
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.bool
import app.portfolioengine.model.int
import app.portfolioengine.model.num
import app.portfolioengine.model.obj
import app.portfolioengine.model.objects
import app.portfolioengine.model.str
import app.portfolioengine.model.strings
import app.portfolioengine.ui.Routes
import app.portfolioengine.ui.components.AppButton
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.Bullets
import app.portfolioengine.ui.components.BusyLine
import app.portfolioengine.ui.components.Disclosure
import app.portfolioengine.ui.components.EmptyState
import app.portfolioengine.ui.components.FeatureInk
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.FeatureSun
import app.portfolioengine.ui.components.Horizon
import app.portfolioengine.ui.components.IconTile
import app.portfolioengine.ui.components.LevelDot
import app.portfolioengine.ui.components.GuideNote
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.OverviewColumn
import app.portfolioengine.ui.components.OverviewHeader
import app.portfolioengine.ui.components.Pill
import app.portfolioengine.ui.components.SectionTitle
import app.portfolioengine.ui.components.prettyDate
import app.portfolioengine.ui.components.sleeveLabel
import app.portfolioengine.ui.theme.LocalTokens
import org.json.JSONObject

/** Tab 1 answers one question: should I rebalance today? */
@Composable
fun TodayTab(vm: MainViewModel, state: UiState, openPlan: () -> Unit, openPortfolio: () -> Unit, go: (String) -> Unit) {
    val d = state.check
    PullToRefreshBox(isRefreshing = state.checking, onRefresh = { vm.runCheck(refresh = true) }, modifier = Modifier.fillMaxSize()) {
        OverviewColumn(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            val date = d?.str("asof")?.takeIf(String::isNotBlank)
            OverviewHeader("Today", date?.let { "Closing prices · ${prettyDate(it)}" }) {
                FilledTonalIconButton(onClick = { vm.runCheck(refresh = true) }, enabled = !state.checking) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh market prices")
                }
            }
            BusyLine(state.checking)
            FlightStrip()

            if (state.checkError != null) {
                AppCard {
                    Text(if (d == null) "Could not run the check" else "Could not refresh", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Muted(state.checkError)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = { vm.runCheck(refresh = true) }) { Text("Try again") }
                    OutlinedButton(onClick = openPortfolio) { Text("Review my holdings") }
                }
                Spacer(Modifier.height(12.dp))
            }

            if (d == null) {
                if (state.checkError == null) {
                    EmptyState(
                        title = if (state.checking) "Preparing your first check" else "Ready for your first check",
                        body = if (state.checking) "Fetching prices and comparing your investments with the model mix."
                            else "Refresh prices to see your allocation and whether any moves are worth reviewing.",
                        action = if (state.checking) null else "Run check",
                        onAction = { vm.runCheck(refresh = true) },
                    )
                }
                return@OverviewColumn
            }

            val warnings = d.strings("warnings")
            if (warnings.isNotEmpty()) {
                AppCard {
                    Text("Data and account alerts", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Muted(warnings.first())
                    if (warnings.size > 1) Disclosure("More alerts (${warnings.size - 1})") { Bullets(warnings.drop(1)) }
                }
                Spacer(Modifier.height(12.dp))
            }

            val estimated = d.obj("verdict").str("basis") == "prices"
            var exact by rememberSaveable { mutableStateOf(false) }
            Horizon {
                if (d.bool("demo")) Pill("Simulated prices", FeatureInk, FeatureSun)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (estimated) "Estimated portfolio value" else "Portfolio value",
                        Modifier.weight(1f), color = FeatureMuted, style = MaterialTheme.typography.labelLarge)
                    if (d.num("nav") >= 100000) {
                        TextButton(onClick = { exact = !exact }) {
                            Text(if (exact) "Compact" else "Exact ₹", color = FeatureSun)
                        }
                    }
                }
                Text(if (exact) Fmt.inr(d.num("nav")) else Fmt.inrShort(d.num("nav")),
                    style = MaterialTheme.typography.displaySmall)
            }
            Spacer(Modifier.height(12.dp))
            Verdict(d, openPlan, openPortfolio)
            val review = d.obj("concentration")
            if (review != null && (review.obj("joint").bool("breach") ||
                    review.objects("rows").any { it.bool("employer") || it.obj("case").bool("breach") || it.str("issue").isNotBlank() })) {
                StockReviewCard(review) { go(Routes.STOCK) }
            }

            val guards = d.objects("guardrails")
            val watch = listOf("reserve", "equity").firstNotNullOfOrNull { topic ->
                guards.firstOrNull { it.str("topic") == topic && it.str("level") == "warn" }
            }
            Spacer(Modifier.height(12.dp))
            when {
                watch != null -> {
                    val topic = watch.str("topic")
                    val action = when (topic) {
                        "reserve" -> "Review savings"
                        else -> "Review risk profile"
                    }
                    GuideNote(watch.str("title"), watch.str("detail"), action) {
                        when (topic) {
                            "reserve" -> go(Routes.OTHERS)
                            else -> go(Routes.PROFILE)
                        }
                    }
                }
                !state.hasProfile -> GuideNote("What should I plan around?",
                    "Add your risk preferences and income so I can personalise the checks and tax estimates.",
                    "Set up profile & armour") { go(Routes.PROFILE) }
                !estimated && state.checkError == null && !state.checking -> {
                    val cost = d.obj("verdict").num("cost") + d.obj("verdict").num("tax")
                    if (cost > 0 && d.obj("verdict").str("call") == "REBALANCE") {
                        GuideNote("What would the switch cost?",
                            "I count ${Fmt.inr(cost)} in estimated fees and extra tax. Check which moves account for it.",
                            "Break down the plan", openPlan)
                    } else {
                        GuideNote("Was holding enough?",
                            "Let’s replay the last year with your current holdings and compare the two paths.",
                            "Compare with holding") { go(Routes.STRATEGY_REPLAY) }
                    }
                }
            }

            AllocationComparison(bySleeve(d.objects("current")), bySleeve(d.objects("target")))
            Mission(Quest.DRIFT)

            val otherGuards = guards.filter { it !== watch }
            if (otherGuards.isNotEmpty()) {
                SectionTitle("Pilot checks · profile")
                AppCard {
                    otherGuards.forEachIndexed { i, g ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Disclosure(g.str("title"), leading = { LevelDot(g.str("level")) }) { Muted(g.str("detail")) }
                    }
                }
            }

            SectionTitle("Radar · market signals")
            Mission(Quest.PRICES)
            AppCard {
                d.objects("factors").forEachIndexed { i, f ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Disclosure(f.str("name"), subtitle = f.str("line"), leading = { LevelDot(f.str("status")) }) { Muted(f.str("detail")) }
                }
                val why = d.strings("policy_why")
                if (why.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Disclosure("How the strategy read the market") { Bullets(why) }
                }
                val crash = d.obj("crash").obj("assess")
                if (crash != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Disclosure(
                        "Crash guard", subtitle = "Level ${crash.int("level")}: ${crash.str("label")}" + if (d.obj("crash").bool("enabled")) "" else " (warnings only)",
                        leading = { LevelDot(if (crash.int("level") >= 2) "warn" else "ok") },
                    ) {
                        Bullets(crash.objects("families").map { (if (it.num("points") > 0) "On: " else "Off: ") + it.str("name") + ". " + it.str("detail") })
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Muted(d.str("tax_note"))
            Spacer(Modifier.height(8.dp))
            Muted(d.str("data_note") + ". Decision support only: the app never places orders. Check tax with a CA before acting.")
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Verdict(d: JSONObject, openPlan: () -> Unit, openPortfolio: () -> Unit) {
    val v = d.obj("verdict")
    val rebalance = v.str("call") == "REBALANCE"
    val pricesMissing = v.str("basis") == "prices"
    val action = when {
        pricesMissing -> "Review holdings"
        rebalance -> "Review proposed moves"
        v.int("n_harvest") > 0 -> "Review tax opportunities"
        v.int("n_trades") > 0 || v.str("basis") == "deferred" -> "See what was held back"
        else -> null
    }
    AppCard {
        val label = when {
            pricesMissing -> "Check prices"
            rebalance -> "Rebalance"
            else -> "Hold your mix"
        }
        val icon = when {
            pricesMissing -> Icons.Filled.WarningAmber
            rebalance -> Icons.Filled.SwapHoriz
            else -> Icons.Filled.Check
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(icon)
            Column(Modifier.weight(1f)) {
                Text("Latest recommendation", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium)
                Text(label, style = MaterialTheme.typography.titleLarge)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(v.str("headline"), style = MaterialTheme.typography.bodyLarge)
        if (!pricesMissing && (v.int("n_trades") > 0 || v.str("basis") == "deferred")) {
            Spacer(Modifier.height(6.dp))
            Muted("Est. fees ${Fmt.inr(v.num("cost"))}  ·  Extra tax ${Fmt.inr(v.num("tax"))}")
        }
        if (pricesMissing) v.strings("reasons").firstOrNull()?.let { Muted(it) }
        val reasons = v.strings("reasons").drop(if (pricesMissing) 1 else 0)
        val previous = d.obj("previous_check")
        if (reasons.isNotEmpty() || previous != null) {
            Disclosure("Why this call?") {
                Bullets(reasons)
                if (previous != null) {
                    val previousCall = if (previous.str("call") == "REBALANCE") "review a rebalance" else "hold"
                    Muted(if (previous.str("call") == v.str("call")) "Same call as ${prettyDate(previous.str("asof"))}."
                          else "On ${prettyDate(previous.str("asof"))} the call was to $previousCall.")
                }
            }
        }
        if (action != null) {
            Spacer(Modifier.height(6.dp))
            AppButton(onClick = if (pricesMissing) openPortfolio else openPlan, modifier = Modifier.fillMaxWidth()) {
                Text(action, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun AllocationComparison(current: Map<String, Double>, target: Map<String, Double>) {
    val currentTotal = current.values.sum()
    val targetTotal = target.values.sum()
    if (currentTotal <= 0.0 && targetTotal <= 0.0) return
    val names = (current.keys + target.keys).filter { current.getOrDefault(it, 0.0) > 0 || target.getOrDefault(it, 0.0) > 0 }
    val colors = LocalTokens.current.series
    val currentShares = names.map { if (currentTotal > 0) current.getOrDefault(it, 0.0) / currentTotal else 0.0 }
    val targetShares = names.map { if (targetTotal > 0) target.getOrDefault(it, 0.0) / targetTotal else 0.0 }
    val both = currentTotal > 0 && targetTotal > 0
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = names.indexOfFirst { it == choice }.coerceAtLeast(0)
    val asset = names[selected]
    SectionTitle("Allocation")
    AppCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(104.dp)) {
                fun ring(shares: List<Double>, radius: Float, width: Float) {
                    var start = -90f
                    shares.forEachIndexed { i, share ->
                        val sweep = (360 * share).toFloat()
                        val gap = if (share >= 1) 0f else minOf(sweep * .18f, 2f)
                        if (sweep > 0) drawArc(
                            colors[i % colors.size].copy(alpha = if (i == selected) 1f else .36f),
                            start + gap / 2, sweep - gap, false,
                            topLeft = center - Offset(radius, radius), size = Size(2 * radius, 2 * radius),
                            style = Stroke(width),
                        )
                        start += sweep
                    }
                }
                if (currentTotal > 0) ring(currentShares, 44.dp.toPx(), 14.dp.toPx())
                if (targetTotal > 0) ring(targetShares, 29.dp.toPx(), 9.dp.toPx())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(asset, style = MaterialTheme.typography.titleMedium)
                if (currentTotal > 0) Muted("Outer · Now ${Fmt.inr(current[asset] ?: 0.0)}")
                if (targetTotal > 0) Muted("Inner · Model ${Fmt.inr(target[asset] ?: 0.0)}")
            }
        }
        Spacer(Modifier.height(14.dp))
        Muted(if (both) "Select a row to compare amounts." else "Select a row to see its value.")
        Spacer(Modifier.height(8.dp))
        Column(Modifier.selectableGroup()) {
            names.forEachIndexed { i, name ->
                val chosen = i == selected
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (chosen) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent)
                    .selectable(chosen, role = Role.RadioButton) { choice = name }
                    .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(colors[i % colors.size], CircleShape))
                    Text(name, Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium)
                    if (currentTotal > 0) Share("Now", currentShares[i], Modifier.weight(1f))
                    if (targetTotal > 0) Share("Model", targetShares[i], Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Share(label: String, fraction: Double, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        Text(Fmt.pct(fraction), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
    }
}

private fun bySleeve(nodes: List<JSONObject>): Map<String, Double> =
    nodes.groupBy { sleeveLabel(it.str("sleeve", "other")) }
        .map { (name, holdings) -> name to holdings.sumOf { it.num("value") } }
        .sortedByDescending { it.second }
        .toMap()
