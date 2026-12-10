package app.portfolioengine.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.Bullets
import app.portfolioengine.ui.components.BusyLine
import app.portfolioengine.ui.components.Disclosure
import app.portfolioengine.ui.components.EmptyState
import app.portfolioengine.ui.components.FeatureInk
import app.portfolioengine.ui.components.FeatureLabel
import app.portfolioengine.ui.components.FeatureMint
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.FeaturePanel
import app.portfolioengine.ui.components.LevelDot
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.OverviewColumn
import app.portfolioengine.ui.components.OverviewHeader
import app.portfolioengine.ui.components.Pill
import app.portfolioengine.ui.components.SectionTitle
import app.portfolioengine.ui.components.Stat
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
            OverviewHeader("Your check-in", date?.let { "Closing prices · ${prettyDate(it)}" }) {
                FilledTonalIconButton(onClick = { vm.runCheck(refresh = true) }, enabled = !state.checking) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh market prices")
                }
            }
            BusyLine(state.checking)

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

            Verdict(d, openPlan, openPortfolio)

            val verdict = d.obj("verdict")
            SectionTitle("Portfolio snapshot")
            AppCard {
                val pricesMissing = verdict.str("basis") == "prices"
                Muted(if (pricesMissing) "Estimated portfolio value" else "Portfolio value")
                Text(Fmt.inrShort(d.num("nav")), style = MaterialTheme.typography.displaySmall)
                val hasMoves = verdict.int("n_trades") > 0 || verdict.str("basis") == "deferred"
                if (!pricesMissing && hasMoves) {
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Stat("Estimated fees", Fmt.inr(verdict.num("cost")))
                        Stat("Estimated extra tax", Fmt.inr(verdict.num("tax")))
                    }
                }
            }

            val guards = d.objects("guardrails")
            val watch = listOf("employer", "reserve", "equity").firstNotNullOfOrNull { topic ->
                guards.firstOrNull { it.str("topic") == topic && it.str("level") == "warn" }
            }
            if (watch != null) {
                SectionTitle("One thing to watch")
                AppCard {
                    Text(watch.str("title"), style = MaterialTheme.typography.titleMedium)
                    Muted(watch.str("detail"))
                    Spacer(Modifier.height(8.dp))
                    when (watch.str("topic")) {
                        "employer" -> OutlinedButton(onClick = openPortfolio) { Text("Review my holdings") }
                        "reserve" -> OutlinedButton(onClick = { go(Routes.OTHERS) }) { Text("Review my savings") }
                        else -> OutlinedButton(onClick = { go(Routes.PROFILE) }) { Text("Review my risk profile") }
                    }
                }
            } else if (!state.hasProfile) {
                Spacer(Modifier.height(12.dp))
                AppCard(onClick = { go(Routes.PROFILE) }) {
                    Text("What should I plan around?", style = MaterialTheme.typography.titleMedium)
                    Muted("Add your risk preferences and income to personalise the allocation checks and tax estimates.")
                }
            }

            AllocationComparison(bySleeve(d.objects("current")), bySleeve(d.objects("target")))

            val otherGuards = guards.filter { it !== watch }
            if (otherGuards.isNotEmpty()) {
                SectionTitle("Your profile checks")
                AppCard {
                    otherGuards.forEachIndexed { i, g ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Disclosure(g.str("title"), leading = { LevelDot(g.str("level")) }) { Muted(g.str("detail")) }
                    }
                }
            }

            SectionTitle("What the engine looked at")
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
    FeaturePanel {
        if (d.bool("demo")) Pill("Simulated prices", FeatureInk, Color(0xFFFFE3A6))
        when {
            pricesMissing -> FeatureLabel("Needs attention", Icons.Filled.WarningAmber, Color(0xFFFFE3A6))
            rebalance -> FeatureLabel("Rebalance", Icons.Filled.SwapHoriz)
            else -> FeatureLabel("Hold your mix", Icons.Filled.Check)
        }
        Text(v.str("headline"), style = MaterialTheme.typography.headlineSmall)
        v.strings("reasons").firstOrNull()?.let {
            Text(it, color = FeatureMuted, style = MaterialTheme.typography.bodyMedium)
        }
        if (action != null) {
            Button(
                onClick = if (pricesMissing) openPortfolio else openPlan,
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(containerColor = FeatureMint, contentColor = FeatureInk),
            ) {
                Text(action, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
    val moreReasons = v.strings("reasons").drop(1)
    val previous = d.obj("previous_check")
    if (moreReasons.isNotEmpty() || previous != null) {
        Spacer(Modifier.height(10.dp))
        AppCard {
            Disclosure("Behind this check-in") {
                if (moreReasons.isNotEmpty()) Bullets(moreReasons)
                if (previous != null) {
                    val previousCall = if (previous.str("call") == "REBALANCE") "review a rebalance" else "hold"
                    Muted(if (previous.str("call") == v.str("call")) "Same call as ${prettyDate(previous.str("asof"))}."
                          else "On ${prettyDate(previous.str("asof"))} the call was to $previousCall.")
                }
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
    SectionTitle("Your allocation")
    AppCard {
        if (currentTotal > 0) {
            Muted("Current mix")
            Spacer(Modifier.height(6.dp))
            MixBar(currentShares, colors)
        }
        if (targetTotal > 0) {
            if (currentTotal > 0) Spacer(Modifier.height(14.dp))
            Muted("Model mix")
            Spacer(Modifier.height(6.dp))
            MixBar(targetShares, colors)
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Muted("Asset class", Modifier.weight(1.5f))
            if (currentTotal > 0) Muted("Current", Modifier.weight(1f))
            if (targetTotal > 0) Muted("Model", Modifier.weight(1f))
        }
        names.forEachIndexed { i, name ->
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1.5f), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(colors[i % colors.size], CircleShape))
                    Text(name, style = MaterialTheme.typography.bodyMedium)
                }
                if (currentTotal > 0) Text(Fmt.pct(currentShares[i], 1), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                if (targetTotal > 0) Text(Fmt.pct(targetShares[i], 1), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun MixBar(shares: List<Double>, colors: List<Color>) {
    Row(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        shares.forEachIndexed { i, share ->
            if (share > 0) {
                Box(Modifier.weight(share.toFloat()).height(10.dp).background(colors[i % colors.size]))
            }
        }
    }
}

private fun bySleeve(nodes: List<JSONObject>): Map<String, Double> =
    nodes.groupBy { sleeveLabel(it.str("sleeve", "other")) }
        .map { (name, holdings) -> name to holdings.sumOf { it.num("value") } }
        .sortedByDescending { it.second }
        .toMap()
