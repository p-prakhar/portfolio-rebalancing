package app.portfolioengine.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.portfolioengine.MainViewModel
import app.portfolioengine.engine.EngineResult
import app.portfolioengine.model.*
import app.portfolioengine.ui.components.*
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.json.JSONObject

@Composable
internal fun StockReviewCard(review: JSONObject, open: () -> Unit) {
    val rows = review.objects("rows")
    val lead = rows.firstOrNull() ?: return
    val joint = review.obj("joint")
    val focus = if (joint.bool("breach") && !lead.obj("case").bool("breach")) joint else lead.obj("case")
    Spacer(Modifier.height(12.dp))
    AppCard(onClick = open) {
        Text(if (lead.bool("employer")) "Employer stock" else "Stock concentration",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        if (focus == null) {
            Text(lead.str("symbol"), style = MaterialTheme.typography.titleLarge)
            Muted(lead.str("issue"))
        } else {
            val names = focus.objects("parts").joinToString(" + ") { it.str("symbol") }
            Text("$names · ${Fmt.pct(focus.num("weight"))} invested", style = MaterialTheme.typography.titleLarge)
            Muted("A 30% fall would cost ${Fmt.inrShort(abs(focus.num("change")))} with other prices and currency unchanged.")
            if (focus.bool("breach")) Text("Above your stress limit of ${Fmt.pct(focus.num("cap"))}",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
            lead.obj("vest_case")?.let { projected ->
                Muted("Next net vest · ${lead.str("symbol")} alone would reach ${Fmt.pct(projected.num("weight"))}" +
                    if (projected.bool("breach")) ", above its limit." else ".")
            }
        }
        AppTextButton(onClick = open) { Text("Review stock risk") }
    }
}

@Composable
fun StockReviewScreen(vm: MainViewModel, replay: Boolean, onBack: () -> Unit, profile: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val d = state.check
    val review = d.obj("concentration")
    val rows = review.objects("rows")
    SubScreen("Stock concentration", onBack) { pad ->
        if (review == null || rows.isEmpty()) {
            Column(Modifier.padding(pad).padding(16.dp)) {
                BusyLine(state.checking)
                Muted(state.checkError ?: if (state.checking) "Updating your check…" else "Add a direct stock and refresh prices to see its risk.")
            }
            return@SubScreen
        }
        val pairNames = review.obj("joint").objects("parts").map { it.str("symbol") }
        val choices = rows.map { it.str("symbol") to it.str("symbol") } +
            if (pairNames.size == 2) listOf("both" to pairNames.joinToString(" + ")) else emptyList()
        var selected by rememberSaveable(choices.toString()) {
            mutableStateOf(if (review.obj("joint").bool("breach") && !rows.first().obj("case").bool("breach")) "both" else choices.first().first)
        }
        var tab by rememberSaveable { mutableStateOf(if (replay) "Replay" else "Risk") }
        val both = selected == "both"
        val group = rows.filter { if (both) it.str("symbol") in pairNames else it.str("symbol") == selected }
            .ifEmpty { listOf(rows.first()) }
        val first = group.first()
        val profileData = d.obj("profile")
        val employer = group.any { it.bool("employer") }
        val savedEmployer = first.str("symbol") == profileData.str("employer_ticker")
        val dates = if (savedEmployer) profileData else null
        val snapshot = if (both) review.obj("joint") else first.obj("case")
        val history = if (both) review.obj("joint_replay") else first.obj("replay")
        key(selected, tab) {
            OverviewColumn(Modifier.fillMaxSize().padding(pad).imePadding().verticalScroll(rememberScrollState())) {
                Spacer(Modifier.height(12.dp))
                Muted("As of ${prettyDate(d.str("asof"))} · INR · ${Fmt.inrShort(review.num("nav"))} invested")
                if (state.checkError != null) Text("Showing a saved check. Refresh prices before acting.", color = MaterialTheme.colorScheme.error)
                if (d.bool("demo")) Text("Simulated prices")
                ChoiceRow(choices, selected, { selected = it })
                ChoiceRow(listOf("Risk" to "Risk", "Lots" to "Tax lots", "Replay" to "Replay"), tab, { tab = it })
                Spacer(Modifier.height(8.dp))
                if (snapshot == null) {
                    EmptyState("Prices needed", first.str("issue"), action = "Refresh prices", onAction = { vm.runCheck(refresh = true) })
                } else when (tab) {
                    "Lots" -> LotReview(group, d.str("tax_note"))
                    "Replay" -> StockReplay(history)
                    else -> {
                        FeaturePanel {
                            Text(group.joinToString("  +  ") { it.str("symbol") }, color = FeatureSun)
                            Text(Fmt.pct(snapshot.num("weight")), style = MaterialTheme.typography.displayMedium)
                            Text("of investments · ${Fmt.pct(group.sumOf { it.num("household") })} of recorded household assets", color = FeatureMuted)
                            HorizontalDivider(color = FeatureMuted.copy(alpha = .3f))
                            Text("${Fmt.inrShort(snapshot.num("risk"))} at risk", style = MaterialTheme.typography.titleLarge)
                            Text("Stress loss vs ${Fmt.inrShort(snapshot.num("budget"))} budget · ${Fmt.pct(snapshot.num("cap"))} weight limit", color = FeatureMuted)
                        }
                        SectionTitle("What to review")
                        AppCard {
                            val closed = futureDate(dates, "blackout_until")
                            val earnings = futureDate(dates, "earnings_date")
                            val due = futureDate(dates, "next_vest_date")
                            if (closed != null) Text("Trading restriction recorded through ${prettyDate(closed)}.",
                                color = MaterialTheme.colorScheme.error)
                            if (earnings != null) Text("Earnings · ${prettyDate(earnings)}. Review renewal trends, revenue, cash flow and guidance. Results can move the price overnight.")
                            if (due != null) Text(if (due <= d.str("asof")) "Reconcile this vest with your holdings before adding shares to the scenario."
                                else "Next vest · ${prettyDate(due)}. Confirm the shares delivered after withholding.")
                            if (dates.str("next_vest_date").isNotBlank() && due == null) Text("Your vest date has passed. Reconcile the shares and update Crew.")
                            Text(if (snapshot.bool("breach"))
                                "Compare reducing the excess in the first permitted window with four smaller reductions. A price recovery may never arrive."
                                else "Within the selected stress budget. Review at the next vest, earnings release or change in exposure.")
                            if (employer) {
                                Spacer(Modifier.height(8.dp))
                                Muted(review.str("window"))
                                val months = review.numOrNull("reserve_months")
                                Muted(if (months == null) "Add monthly expenses to test six months without pay or further awards."
                                    else "Outside cash and liquid debt cover ${Fmt.price(months)} months. Six-month shortfall · ${Fmt.inrShort(review.num("reserve_gap"))}.")
                            }
                            AppTextButton(onClick = profile) { Text("Edit limits & dates in Profile → Crew") }
                        }
                        ScenarioLab(vm, review, group, dates, snapshot, d.str("asof"))
                        group.forEach { StockHistory(it) }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

private fun futureDate(profile: JSONObject?, field: String): String? =
    profile.str(field).takeIf { runCatching { !LocalDate.parse(it).isBefore(LocalDate.now()) }.getOrDefault(false) }

@Composable
private fun ScenarioLab(vm: MainViewModel, review: JSONObject, group: List<JSONObject>, profile: JSONObject?, snapshot: JSONObject, asOf: String) {
    val first = group.first()
    val planned = if (profile.str("next_vest_date").isBlank() ||
        (futureDate(profile, "next_vest_date") != null && profile.str("next_vest_date") > asOf))
        profile.num("next_vest_shares") else 0.0
    var move by rememberSaveable { mutableIntStateOf(-30) }
    var other by rememberSaveable { mutableIntStateOf(-30) }
    var fx by rememberSaveable { mutableIntStateOf(0) }
    var vest by rememberSaveable(planned) { mutableStateOf(if (planned > 0) planned.toBigDecimal().stripTrailingZeros().toPlainString() else "") }
    val net = if (vest.isBlank()) 0.0 else vest.toDoubleOrNull()?.takeIf { it in 0.0..1e8 }
    val inputs = group.map { row ->
        JSONObject().apply { for (k in listOf("symbol", "price", "qty", "employer", "usd", "drawdown")) put(k, row.opt(k)) }
    }
    val payload = jsonOf("positions" to inputs, "nav" to review.num("nav"), "budget" to review.num("budget"),
        "decline" to review.num("decline"), "move" to move/100.0, "second" to other/100.0, "fx" to fx/100.0, "vest" to net)
    val unchanged = net == 0.0 && move == -30 && other == -30 && fx == 0
    var answer by remember(payload) { mutableStateOf(if (unchanged) snapshot else null) }
    var error by remember(payload) { mutableStateOf<String?>(null) }
    LaunchedEffect(payload) {
        if (unchanged || net == null) return@LaunchedEffect
        delay(120)
        when (val result = vm.call("stock_scenario", payload)) {
            is EngineResult.Ok -> answer = result.obj
            is EngineResult.Err -> error = result.message
        }
    }
    SectionTitle("What if the price changes?")
    AppCard {
        for ((index, row) in group.withIndex()) {
            val unit = if (row.bool("usd")) "USD" else "INR"
            ScenarioSlider("${row.str("symbol")} in $unit", if (index == 0) move else other, -100, 60) {
                if (index == 0) move = it else other = it
            }
        }
        if (group.any { it.bool("usd") }) ScenarioSlider("Rupees per dollar", fx, -15, 15) { fx = it }
        if (first.bool("employer")) NumberField(vest, { vest = it }, "Next vest · net ${first.str("symbol")} shares",
            help = "Only in this scenario. Holdings stay unchanged.")
        val result = answer
        when {
            net == null -> Muted("Enter a valid number of delivered shares.")
            error != null -> Muted(error.orEmpty())
            result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                Text("Exposure ${Fmt.pct(result.num("weight"))} · limit ${Fmt.pct(result.num("cap"))}", style = MaterialTheme.typography.titleMedium)
                val total = result.num("total")
                val before = result.num("change")
                val after = result.num("after")
                ImpactBar(if (net > 0) "After vest" else "As held", before, total)
                ImpactBar("Within limit", after, total)
                if (result.bool("breach")) {
                    for (part in result.objects("parts")) {
                        Text("${part.str("symbol")} · ${Fmt.qty(part.num("keep"))} retained, ${Fmt.qty(part.num("excess"))} above limit")
                    }
                    val staged = result.num("staged_risk")
                    Text("After one of four equal reductions, the stress loss would still be ${Fmt.inrShort(staged)}.",
                        style = MaterialTheme.typography.bodyMedium)
                    Muted(if (staged > result.num("budget"))
                        "That exceeds the ${Fmt.inrShort(result.num("budget"))} budget. If it is a hard limit, review faster diversification at the first permitted opportunity."
                        else "Recheck after each reduction and vest. The staged comparison assumes flat prices and allows fractional shares.")
                    Muted("With prices flat, dilution alone would take ${Fmt.inrShort(result.num("dilute"))} invested outside these shares.")
                }
                if (net > 0) Muted("Adds ${Fmt.inrShort(result.num("extra"))} before the shock. ${if (result.bool("breach")) "Review excess shares at delivery." else "Still inside the stress budget."}")
            }
        }
        AppTextButton(onClick = { move = -30; other = -30; fx = 0; vest = "" }) { Text("Reset to current holdings") }
        Disclosure("How this limit works") {
            Muted("Budget ${Fmt.pct(review.num("budget"))} ÷ stress loss. Each stock uses the larger of ${Fmt.pct(review.num("decline"))} and its observed INR drawdown. For a pair the falls happen together and both positions scale down proportionally.")
            for (part in snapshot.objects("parts")) Muted("${part.str("symbol")} stress · ${Fmt.pct(part.num("stress"))}")
            Muted("Retained shares round down when trimming. Other assets and reinvested proceeds stay flat in rupees. Taxes, fees and trading restrictions are excluded. These are examples. Losses can exceed the test.")
        }
    }
}

@Composable
private fun ScenarioSlider(label: String, value: Int, low: Int, high: Int, change: (Int) -> Unit) {
    Text("$label  ·  ${if (value > 0) "+" else ""}$value%", style = MaterialTheme.typography.labelLarge)
    Slider(value = value.toFloat(), onValueChange = { change(it.roundToInt()) },
        valueRange = low.toFloat()..high.toFloat(), modifier = Modifier.semantics { contentDescription = label })
}

@Composable
private fun ImpactBar(label: String, amount: Double, total: Double) {
    Spacer(Modifier.height(10.dp))
    Text("$label · ${Fmt.signedInr(amount)} (${Fmt.pct(amount / total)})", style = MaterialTheme.typography.bodyMedium)
    LinearProgressIndicator(progress = { (abs(amount) / total).toFloat().coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        color = if (amount < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

@Composable
private fun StockHistory(row: JSONObject) {
    SectionTitle("${row.str("symbol")} · price history")
    AppCard {
        Text("${Fmt.qty(row.num("qty"))} shares · ${Fmt.inrShort(row.num("value"))} · ${Fmt.pct(row.num("weight"))} invested")
        Muted("${row.int("sessions")} daily returns · INR on the portfolio calendar")
        if (row.str("trend").isNotBlank()) Text("Price trend · ${row.str("trend")}")
        if (row.int("sessions") < 20) {
            Muted("Too few closes to estimate volatility. The selected stress assumption still applies.")
        } else {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in listOf(20, 60, 252)) Stat("$n days", row.numOrNull("vol$n")?.let { Fmt.pct(it) } ?: "N/A")
            }
            Muted("Annualised volatility. Short windows can be dominated by one large move.")
            row.numOrNull("vol20")?.let { vol ->
                val daily = row.num("value") * vol / kotlin.math.sqrt(252.0)
                Text("Recent daily swings · ${Fmt.inrShort(daily)} at this position size")
                Muted("One standard deviation over the last 20 daily returns. A large overnight move can cost more.")
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text("Largest fall · ${Fmt.pct(row.num("drawdown"))}")
            Muted("${prettyDate(row.str("peak"))} to ${prettyDate(row.str("trough"))} · up to five years of closes")
            Text("Worst day in the last year · ${Fmt.pct(row.num("worst"))} on ${prettyDate(row.str("worst_day"))}")
            row.numOrNull("beta")?.let {
                Muted("Beta ${Fmt.price(it)} · correlation ${Fmt.price(row.num("correlation"))} with ${row.str("benchmark")} across ${row.int("matched")} returns. Beta alone misses company-specific risk.")
            }
        }
    }
}

@Composable
private fun LotReview(group: List<JSONObject>, note: String) {
    Muted("Recorded lots only. Verify allotment dates, payroll fair value, exchange rates and matching rules with a tax adviser.")
    for (stock in group) {
        val lots = stock.objects("lots")
        SectionTitle("${stock.str("symbol")} · ${Fmt.signedInr(stock.num("gain"))}")
        AppCard {
            Muted("${lots.size} lots · ${lots.count { it.num("gain") < 0 }} below cost. Unrealised losses do not create a cash refund.")
            for (lot in lots) {
                HorizontalDivider(Modifier.padding(top = 8.dp))
                Disclosure("${prettyDate(lot.str("date"))} · ${Fmt.qty(lot.num("qty"))} shares",
                    subtitle = "${Fmt.signedInr(lot.num("gain"))} · " + if (lot.bool("long_term")) "Long term" else "Short term") {
                    Text("Recorded cost ${Fmt.inr(lot.num("cost"))}")
                    Text("Estimated tax change now ${Fmt.signedInr(lot.num("tax_now"))}")
                    if (!lot.bool("long_term") && lot.str("lt_date").isNotBlank()) {
                        Muted("Estimated long-term date · ${prettyDate(lot.str("lt_date"))}")
                        if (lot.num("saving") > 0) {
                            Text("Potential saving ${Fmt.inr(lot.num("saving"))}. A ${Fmt.pct(lot.num("break_even"), 2)} price fall would cost that much before tax.")
                            lot.numOrNull("wait_fall")?.let { fall ->
                                Muted("Over comparable ${lot.int("wait_sessions")}-session periods, the largest historical loss was ${Fmt.pct(fall)}." +
                                    if (fall > lot.num("break_even")) " A repeat would outweigh that saving." else " A larger loss is possible.")
                            }
                        } else Muted("No estimated gain-rate saving from waiting at this price.")
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Muted("Each lot is modelled separately against the same realised gains and rates. Do not add the estimates. Future tax years and actual fills may differ.")
    if (note.isNotBlank()) Muted(note)
}

@Composable
private fun StockReplay(history: JSONObject?) {
    val paths = history.objects("paths")
    if (history == null || paths.isEmpty()) {
        EmptyState("A full year is needed", "Refresh prices for the selected stocks and their index benchmarks. Missing observations are never filled by the replay.")
        return
    }
    var index by rememberSaveable { mutableIntStateOf(1) }
    val days = remember(history) { history.strings("days").map { LocalDate.parse(it).toEpochDay() } }
    val hold = paths.first()
    val path = paths[index]
    val colors = MaterialTheme.colorScheme
    fun values(p: JSONObject) = p.getJSONArray("values").let { array -> List(days.size) { array.getDouble(it) } }
    val base = remember(history) { values(hold) }
    val alternative = remember(history, index) { values(path) }
    val events = path.objects("events")
    val markers = events.mapNotNull { event ->
        val i = days.indexOf(LocalDate.parse(event.str("day")).toEpochDay())
        if (i < 0) null else ChartMarker(i, alternative[i], colors.tertiary)
    }
    Text("Last 12 months · ₹100 at the start", style = MaterialTheme.typography.titleMedium)
    ChoiceRow(paths.indices.drop(1).map { it to paths[it].str("name") }, index, { index = it })
    AppCard {
        Text("${Fmt.pct(path.num("change"))} return · ${Fmt.pct(path.num("drawdown"))} peak-to-trough loss", style = MaterialTheme.typography.titleMedium)
        Muted("Held throughout · ${Fmt.pct(hold.num("change"))} return · ${Fmt.pct(hold.num("drawdown"))} fall")
        TimeSeriesChart(days, "Value of ₹100", listOf(
            ChartSeries("Hold", base, colors.tertiary, dashed = true),
            ChartSeries(path.str("name"), alternative, colors.primary),
        ), markers) { i ->
            if (i != null) Text("${prettyDate(LocalDate.ofEpochDay(days[i]).toString())} · Hold ₹${Fmt.price(base[i])} · Alternative ₹${Fmt.price(alternative[i])}")
        }
        if (events.isEmpty()) Muted("No switch was triggered in this period.")
        for (event in events) {
            Text("${prettyDate(event.str("day"))} · moved ${Fmt.pct(event.num("fraction"))} of original shares", style = MaterialTheme.typography.bodyMedium)
        }
    }
    Spacer(Modifier.height(12.dp))
    Muted("Starts at the current weight of ${Fmt.pct(history.num("weight"))}. Only the selected positions move. Each switch buys ${history.str("funds")}. Other assets stay flat in INR. No vests, tax, fees or trading restrictions.")
    Muted("A fixed 10% starting limit avoids using later price falls to set a past target. Four tranches split the initial excess over months 0, 3, 6 and 9. The rally rule waits for a 10% month-end rise. The band trims above 15% toward 10%. Month-end signals trade on the following session.")
}
