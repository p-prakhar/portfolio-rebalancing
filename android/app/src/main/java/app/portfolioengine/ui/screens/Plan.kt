package app.portfolioengine.ui.screens

import app.portfolioengine.ui.components.Mission
import app.portfolioengine.model.Quest
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.UiState
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.bool
import app.portfolioengine.model.jsonOf
import app.portfolioengine.model.num
import app.portfolioengine.model.obj
import app.portfolioengine.model.objects
import app.portfolioengine.model.str
import app.portfolioengine.model.strings
import app.portfolioengine.ui.components.AppButton
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.AppTextButton
import app.portfolioengine.ui.components.Bullets
import app.portfolioengine.ui.components.BusyLine
import app.portfolioengine.ui.components.ChoiceRow
import app.portfolioengine.ui.components.DateField
import app.portfolioengine.ui.components.Disclosure
import app.portfolioengine.ui.components.EmptyState
import app.portfolioengine.ui.components.FeatureInk
import app.portfolioengine.ui.components.FeatureLabel
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.FeaturePanel
import app.portfolioengine.ui.components.FeatureSun
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.NumberField
import app.portfolioengine.ui.components.OverviewColumn
import app.portfolioengine.ui.components.OverviewHeader
import app.portfolioengine.ui.components.Pill
import app.portfolioengine.ui.components.SectionTitle
import app.portfolioengine.ui.components.SideChip
import app.portfolioengine.ui.components.Stat
import app.portfolioengine.ui.components.prettyDate
import java.time.LocalDate
import org.json.JSONObject

/** Tab 2: the trades, why each one, what it costs, and the order to do them in. */
@Composable
fun PlanTab(vm: MainViewModel, state: UiState, openPortfolio: () -> Unit, openLab: () -> Unit, openStocks: () -> Unit) {
    val d = state.check
    var marking by remember(d) { mutableStateOf<JSONObject?>(null) }
    OverviewColumn(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        OverviewHeader("Flight plan", d?.str("asof")?.takeIf(String::isNotBlank)?.let { "Closing prices · ${prettyDate(it)}" })
        BusyLine(state.checking)
        if (d == null) {
            EmptyState("No plan yet", state.checkError ?: "The plan appears after the first check on the Today tab.")
            return@OverviewColumn
        }
        val verdict = d.obj("verdict")
        val hold = verdict.str("call") != "REBALANCE"
        val missingPrices = verdict.str("basis") == "prices"
        val (harvests, moves) = d.objects("trades").partition { it.str("kind").startsWith("harvest") }
        if (state.checkError != null) {
            AppCard {
                Text("Showing the last available plan", style = MaterialTheme.typography.titleMedium)
                Muted("The most recent refresh failed. Try refreshing prices from Today.")
            }
            Spacer(Modifier.height(12.dp))
        }
        FeaturePanel {
            if (d.bool("demo")) Pill("Simulated prices", FeatureInk, FeatureSun)
            when {
                missingPrices -> FeatureLabel("Needs attention", Icons.Filled.WarningAmber, Color(0xFFFFE3A6))
                hold -> FeatureLabel("Hold your mix", Icons.Filled.Check)
                else -> FeatureLabel("Rebalance", Icons.Filled.SwapHoriz)
            }
            Text(verdict.str("headline"), style = MaterialTheme.typography.headlineSmall)
            if (hold) {
                verdict.strings("reasons").firstOrNull()?.let { Text(it, color = FeatureMuted) }
            } else {
                Text("Review each move, then record any trade you place in your broker.", color = FeatureMuted)
            }
        }
        d.obj("concentration")?.let { StockReviewCard(it, openStocks) }
        Mission(if (missingPrices) Quest.PRICES else if (hold) Quest.HOLD else Quest.COST)
        if (missingPrices) {
            Spacer(Modifier.height(12.dp))
            AppButton(onClick = openPortfolio, modifier = Modifier.fillMaxWidth()) { Text("Review holdings") }
            Spacer(Modifier.height(24.dp))
            return@OverviewColumn
        }
        if (hold && moves.isEmpty() && harvests.isEmpty()) {
            Spacer(Modifier.height(12.dp))
            AppCard {
                Text("How did this strategy do?", style = MaterialTheme.typography.titleMedium)
                Muted("Replay the last year using your holdings or compare strategies over a decade.")
                AppTextButton(onClick = openLab) { Text("Open Time Machine") }
            }
        }
        if (!hold && moves.isNotEmpty()) {
            SectionTitle("Proposed moves")
            AppCard {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat("Moves", moves.size.toString())
                    Stat("Estimated fees", Fmt.inr(verdict.num("cost")))
                    Stat("Estimated extra tax", Fmt.inr(verdict.num("tax")))
                }
            }
            Spacer(Modifier.height(12.dp))
            val timing = d.strings("timing")
            if (timing.isNotEmpty()) {
                AppCard {
                    Text("When to place them", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Bullets(timing)
                }
                Spacer(Modifier.height(12.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                moves.forEachIndexed { index, trade ->
                    TradeCard(trade, position = "Move ${index + 1} of ${moves.size}") { marking = trade }
                }
            }
        } else if (moves.isNotEmpty()) {
            SectionTitle("Considered this time")
            AppCard { Bullets(moves.map { "${it.str("side").replaceFirstChar { c -> c.uppercase() }} ${it.str("symbol")} · ${Fmt.inr(it.num("value"))}" }) }
        }
        val steps = d.objects("steps")
        if (!hold && steps.isNotEmpty()) {
            SectionTitle("Flight checklist · step by step")
            AppCard {
                steps.forEachIndexed { i, s ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Disclosure(s.str("title"), leading = { StepNumber(i + 1) }) {
                        Muted(s.str("detail"))
                        val why = s.strings("why")
                        if (why.isNotEmpty()) {
                            Spacer(Modifier.height(8.dp))
                            Bullets(why)
                        }
                    }
                }
            }
        }

        if (harvests.isNotEmpty()) {
            SectionTitle("Optional tax opportunities")
            Mission(Quest.INCOME)
            Muted("Each pair shows a sale and a repurchase. Open the sale to see the estimated tax effect and the holding period that starts again.")
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (t in harvests) TradeCard(t) { marking = t }
            }
        }

        val held = d.strings("blocked") + d.strings("deferred")
        val notes = d.strings("notes")
        if (held.isNotEmpty() || notes.isNotEmpty()) {
            SectionTitle("Also worth knowing")
            AppCard {
                if (held.isNotEmpty()) Disclosure("Moves held back", subtitle = "${held.size} considered and not taken") { Bullets(held) }
                if (held.isNotEmpty() && notes.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (notes.isNotEmpty()) Disclosure("Notes on your holdings", subtitle = "${notes.size} note${if (notes.size == 1) "" else "s"}") { Bullets(notes) }
            }
        }

        if (d.bool("window_open")) {
            Spacer(Modifier.height(16.dp))
            AppCard {
                Text("Placed everything?", style = MaterialTheme.typography.titleMedium)
                Muted("Record each trade you placed so your lots stay up to date, then close the waiting window.")
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = vm::closeWindow) { Text("Close the window") }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    marking?.let { t ->
        MarkDoneDialog(t, onDismiss = { marking = null }) { qty, price, date ->
            vm.mutate("apply_trade", jsonOf("symbol" to t.str("symbol"), "side" to t.str("side"), "qty" to qty, "price" to price, "date" to date), done = {
                vm.say("Recorded. Your lots are updated.")
            })
            marking = null
        }
    }
}

@Composable
private fun StepNumber(n: Int) {
    Text("$n", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(18.dp))
}

@Composable
private fun TradeCard(t: JSONObject, position: String? = null, onDone: () -> Unit) {
    AppCard {
        if (position != null) {
            Muted(position)
            Spacer(Modifier.height(8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SideChip(t.str("side"))
                Text(t.str("symbol"), style = MaterialTheme.typography.titleLarge)
            }
            Stat("Est. order value", Fmt.inr(t.num("value")), Modifier.weight(0.85f))
        }
        Spacer(Modifier.height(6.dp))
        if (t.str("symbol") == "CASH") Muted("Park it in a liquid or arbitrage fund, or leave it in your bank sweep.")
        else {
            Muted("${Fmt.qty(t.num("qty"))} units · estimated ₹${Fmt.price(t.num("price"))} per unit")
            if (t.str("currency") == "USD") Muted("Broker quotes in USD · ${t.str("platform")}")
        }
        Spacer(Modifier.height(12.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Fees", Fmt.inr(t.num("cost")))
            Stat("Est. tax effect", Fmt.signedInr(t.num("tax_now")))
            Stat("Type", kindLabel(t.str("kind")))
        }
        Spacer(Modifier.height(6.dp))
        Disclosure("Why this move?", subtitle = t.strings("why").firstOrNull()) {
            Bullets(t.strings("why").drop(1))
            if (t.str("symbol") != "CASH") Muted(t.str("order_units"))
            val lots = t.objects("lots")
            if (lots.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Muted("Lots used, oldest first: " + lots.joinToString("; ") { "${Fmt.qty(it.num("qty"))} bought ${prettyDate(it.str("buy_date"))}" })
            }
        }
        if (t.str("symbol") != "CASH") {
            AppTextButton(onClick = onDone, modifier = Modifier.align(Alignment.End)) { Text("Record trade") }
        }
    }
}

private fun kindLabel(kind: String): String = when (kind) {
    "rebalance" -> "Rebalance"
    "risk_exit" -> "Cut risk"
    "harvest_gain" -> "Harvest gain"
    "harvest_loss" -> "Harvest loss"
    else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@Composable
private fun MarkDoneDialog(t: JSONObject, onDismiss: () -> Unit, onSave: (Double, Double, String) -> Unit) {
    val foreign = t.str("currency") == "USD"
    var currency by remember { mutableStateOf(if (foreign) "USD" else "INR") }
    val suggestedQty = if (t.str("venue").startsWith("nse_")) kotlin.math.floor(t.num("qty")) else t.num("qty")
    var qty by remember { mutableStateOf(suggestedQty.toString()) }
    var price by remember { mutableStateOf("") }
    var fx by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(LocalDate.now().toString()) }
    val q = qty.toDoubleOrNull()
    val entered = price.toDoubleOrNull()
    val rate = if (currency == "USD") fx.toDoubleOrNull() else 1.0
    val p = if (entered != null && entered > 0 && rate != null && rate > 0) (entered * rate).takeIf { it.isFinite() } else null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${if (t.str("side") == "sell") "Sold" else "Bought"} ${t.str("symbol")}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Muted("Enter what actually happened so the tax lots stay exact.")
                Spacer(Modifier.height(4.dp))
                NumberField(qty, { qty = it }, "Quantity")
                if (foreign) ChoiceRow(listOf("USD" to "USD fill", "INR" to "INR equivalent"), currency, {
                    if (currency != it) { currency = it; price = "" }
                })
                NumberField(price, { price = it }, "Actual price per unit ($currency)")
                if (currency == "USD") {
                    NumberField(fx, { fx = it }, "INR per USD on the trade date")
                    if (p != null) Muted("Recorded at ₹${Fmt.price(p)} per unit")
                }
                DateField("Date", date, { date = it })
            }
        },
        confirmButton = { AppTextButton(enabled = q != null && q > 0 && p != null && p > 0, onClick = { onSave(q!!, p!!, date) }) { Text("Save") } },
        dismissButton = { AppTextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
