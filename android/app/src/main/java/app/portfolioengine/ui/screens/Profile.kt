package app.portfolioengine.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.engine.EngineResult
import app.portfolioengine.model.*
import app.portfolioengine.ui.components.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class Gear(val title: String, val hint: String, val icon: ImageVector, val quest: Quest) {
    ARMOUR("Armour", "Insurance & cash", Icons.Filled.Shield, Quest.ARMOUR),
    COURSE("Compass", "Age & risk", Icons.Filled.Explore, Quest.RISK),
    INCOME("Fuel", "Income & tax", Icons.Filled.LocalGasStation, Quest.INCOME),
    STOCK("Crew", "Employer stock", Icons.Filled.Business, Quest.STOCK),
}

private val money = mapOf(
    "monthly_expenses_inr" to Gear.ARMOUR, "health_cover_inr" to Gear.ARMOUR, "term_cover_inr" to Gear.ARMOUR,
    "credit_card_limit_inr" to Gear.ARMOUR, "gross_salary_inr" to Gear.INCOME, "rsu_perquisite_inr" to Gear.INCOME,
    "other_income_inr" to Gear.INCOME, "deductions_inr" to Gear.INCOME, "carried_st_loss_inr" to Gear.INCOME,
    "carried_lt_loss_inr" to Gear.INCOME,
)

private val fieldSaver = Saver<SnapshotStateMap<String, String>, String>(
    save = { JSONObject(it.toMap()).toString() },
    restore = { raw ->
        val obj = JSONObject(raw)
        mutableStateMapOf<String, String>().apply { for (k in obj.keys()) put(k, obj.getString(k)) }
    },
)

private fun draft(f: Map<String, String>): String {
    val o = JSONObject()
    for ((k, value) in f) when (k) {
        "age", "horizon_years", "stock_budget_pct", "stock_stress_pct" -> o.put(k, value.toIntOrNull())
        "next_vest_shares" -> o.put(k, value.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0)
        "count_backups", "has_rsu" -> o.put(k, value.toBoolean())
        "employer_ticker" -> o.put(k, if (f["has_rsu"].toBoolean()) value else "")
        in money -> o.put(k, Fmt.parseAmount(value)?.takeIf { it.isFinite() } ?: 0.0)
        else -> o.put(k, value)
    }
    return o.toString()
}

@Composable
fun ProfileScreen(vm: MainViewModel, onBack: () -> Unit, openStock: Boolean = false) {
    val f = rememberSaveable(saver = fieldSaver) { mutableStateMapOf<String, String>() }
    var original by rememberSaveable { mutableStateOf("") }
    var gear by rememberSaveable { mutableStateOf(if (openStock) Gear.STOCK else Gear.ARMOUR) }
    var attempt by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<JSONObject?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(attempt) {
        if (original.isNotEmpty()) return@LaunchedEffect
        error = null
        when (val r = vm.call("profile")) {
            is EngineResult.Err -> error = r.message
            is EngineResult.Ok -> {
                val p = r.obj.obj("profile")
                for (k in listOf("age", "horizon_years", "stock_budget_pct", "stock_stress_pct")) f[k] = p.int(k).toString()
                for (k in listOf("risk", "tax_regime", "employer_ticker", "next_vest_date", "earnings_date", "blackout_until")) f[k] = p.str(k)
                f["next_vest_shares"] = p.num("next_vest_shares").let { if (it > 0) it.toBigDecimal().stripTrailingZeros().toPlainString() else "" }
                for (k in listOf("has_rsu", "count_backups")) f[k] = p.bool(k).toString()
                for (k in money.keys) f[k] = p.num(k).let { if (it > 0) java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() else "" }
                original = JSONObject(f.toMap()).toString()
                preview = r.obj
            }
        }
    }
    val loaded = original.isNotBlank()
    val dirty = loaded && remember(original) {
        val o = JSONObject(original)
        o.keys().asSequence().associateWith { o.getString(it) }
    } != f.toMap()
    val invalid = money.keys.firstOrNull { k ->
        val value = f[k].orEmpty()
        value.isNotBlank() && Fmt.parseAmount(value)?.let { it.isFinite() && it >= 0 } != true
    }
    val problem = when {
        !loaded -> null
        (f["age"]?.toIntOrNull() ?: 0) !in 18..100 -> "Enter an age from 18 to 100 in Compass."
        (f["horizon_years"]?.toIntOrNull() ?: 0) !in 1..60 -> "Enter a horizon of 1 to 60 years in Compass."
        (f["stock_budget_pct"]?.toIntOrNull() ?: 0) !in 1..15 -> "Set a whole percentage from 1 to 15 for stock risk in Crew."
        (f["stock_stress_pct"]?.toIntOrNull() ?: 0) !in 20..100 -> "Set a whole percentage from 20 to 100 for a stock fall in Crew."
        !f["next_vest_shares"].isNullOrBlank() && f["next_vest_shares"]?.toDoubleOrNull()?.let { it in 0.0..1e8 } != true ->
            "Check the net vest shares in Crew."
        invalid != null -> "Check the amount in ${money[invalid]?.title}. Use zero or a positive amount."
        else -> null
    }
    val payload = if (loaded && problem == null) draft(f) else null
    LaunchedEffect(payload) {
        if (!loaded) return@LaunchedEffect
        preview = null
        error = null
        if (payload == null) return@LaunchedEffect
        delay(220)
        when (val r = vm.call("preview_profile", payload)) {
            is EngineResult.Ok -> preview = r.obj
            is EngineResult.Err -> error = r.message
        }
    }
    val leave: () -> Unit = { if (!saving) { if (dirty) discard = true else onBack() } }
    BackHandler(onBack = leave)
    if (discard) AlertDialog(
        onDismissRequest = { discard = false }, title = { Text("Discard profile edits?") },
        text = { Text("Your saved numbers will stay as they are.") },
        confirmButton = { TextButton(onClick = onBack) { Text("Discard edits") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } },
    )
    SubScreen("Profile & income", leave, actions = { MissionButton(gear.quest) }, bottomBar = {
        if (loaded) ActionBar(if (saving) "Saving…" else "Save profile", enabled = payload != null && !saving, error = problem ?: error) {
            if (payload != null && !saving) {
                saving = true
                scope.launch {
                    when (val r = vm.call("save_profile", payload)) {
                        is EngineResult.Err -> { error = r.message; saving = false }
                        is EngineResult.Ok -> {
                            vm.profileSaved()
                            vm.say("Profile saved.")
                            onBack()
                        }
                    }
                }
            }
        }
    }) { pad ->
        OverviewColumn(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            PilotCard(profile = true)
            if (!loaded) {
                if (error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else {
                    Muted(error.orEmpty())
                    AppTextButton({ attempt++ }) { Text("Load profile again") }
                }
                return@OverviewColumn
            }
            Muted("Adjust your plan’s limits and tax estimates. Amounts are optional. Save applies all four sections.")
            Spacer(Modifier.height(12.dp))
            for (pair in Gear.entries.chunked(2)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (slot in pair) {
                        val active = slot == gear
                        val colors = MaterialTheme.colorScheme
                        Surface(onClick = { gear = slot }, modifier = Modifier.weight(1f).fillMaxHeight().semantics { selected = active },
                            shape = RoundedCornerShape(18.dp),
                            color = if (active) colors.primary else colors.surfaceContainerLow,
                            contentColor = if (active) colors.onPrimary else colors.onSurface) {
                            Column(Modifier.padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Icon(slot.icon, null)
                                    if (active) Icon(Icons.Filled.CheckCircle, null, Modifier.size(18.dp))
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(slot.title, style = MaterialTheme.typography.titleMedium)
                                Text(slot.hint, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            val v = preview
            Column(Modifier.animateContentSize()) {
                when (gear) {
                    Gear.ARMOUR -> {
                        NightSky(tint = Sector.SUIT.tint) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Patch(Sector.SUIT, Modifier.size(56.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("ARMOUR  /  POLICY COVER", style = MaterialTheme.typography.labelMedium, color = Sector.SUIT.tint)
                                    Text("Insurance", style = MaterialTheme.typography.headlineSmall)
                                }
                            }
                            for ((k, label) in listOf("health_cover_inr" to "Health", "term_cover_inr" to "Term life")) {
                                val amount = Fmt.parseAmount(f[k].orEmpty())
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(label, Modifier.weight(1f))
                                    Text(if (amount != null && amount.isFinite() && amount >= 0) Fmt.inrShort(amount) else "Unlisted", color = Ice)
                                }
                            }
                            Text("These are your entries. Cover adequacy is unassessed.", style = MaterialTheme.typography.bodySmall, color = FeatureMuted)
                        }
                        Spacer(Modifier.height(8.dp))
                        Money(f, "health_cover_inr", "Health insurance cover", "Employer group cover plus your own")
                        Money(f, "term_cover_inr", "Term life cover", "Enter the sum insured")
                        SectionTitle("Reserve tank · cash buffer")
                        Money(f, "monthly_expenses_inr", "Monthly expenses", "Used for the emergency fund check")
                        Money(f, "credit_card_limit_inr", "Total credit card limit", "A credit limit is borrowed money")
                        ToggleRow("Count my backups", "Allow insurance and card limits to reduce the model’s cash target", f["count_backups"].toBoolean()) {
                            f["count_backups"] = it.toString()
                        }
                        if (v != null) AppCard {
                            val months = v.int("emergency_months")
                            val expense = Fmt.parseAmount(f["monthly_expenses_inr"].orEmpty()) ?: 0.0
                            Text("Buffer preview · $months months", style = MaterialTheme.typography.titleMedium)
                            if (expense > 0) Text(Fmt.inr(expense * months), style = MaterialTheme.typography.titleLarge)
                            Disclosure("How the engine counts backups") { Muted(v.str("emergency_note")) }
                        }
                    }
                    Gear.COURSE -> {
                        SectionTitle("Compass · time & risk")
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            NumberField(f["age"].orEmpty(), { f["age"] = it }, "Age", Modifier.weight(1f))
                            NumberField(f["horizon_years"].orEmpty(), { f["horizon_years"] = it }, "Years to goal", Modifier.weight(1.4f))
                        }
                        Text("Risk appetite", style = MaterialTheme.typography.labelLarge)
                        ChoiceRow(listOf("conservative" to "Conservative", "moderate" to "Moderate", "aggressive" to "Aggressive"),
                            f["risk"].orEmpty(), { f["risk"] = it })
                        if (v != null) NightSky {
                            Text("Model equity guide", color = FeatureMuted)
                            Text(Fmt.pct(v.num("equity_cap"), 0), style = MaterialTheme.typography.headlineMedium)
                            LinearProgressIndicator(progress = { v.num("equity_cap").toFloat() }, modifier = Modifier.fillMaxWidth(), color = Ice, trackColor = FeatureMuted.copy(.25f))
                            Text("A rule of thumb based on age and risk appetite across all assets.", color = FeatureMuted)
                        }
                    }
                    Gear.INCOME -> {
                        SectionTitle("Fuel · income this financial year")
                        Text("Tax regime", style = MaterialTheme.typography.labelLarge)
                        ChoiceRow(listOf("new" to "New", "old" to "Old"), f["tax_regime"].orEmpty(), { f["tax_regime"] = it })
                        if (v.str("tax_note").isNotEmpty()) AppCard { Muted("Preview · ${v.str("tax_note")}") }
                        Money(f, "gross_salary_inr", "Gross salary, without RSUs", "Form 16 Part B, or 12 times the monthly gross")
                        Money(f, "rsu_perquisite_inr", "RSU or ESPP income taxed as salary", "Payslip stock perquisite lines")
                        Money(f, "other_income_inr", "Other income", "Interest, dividends and rent, from the AIS")
                        if (f["tax_regime"] == "old") Money(f, "deductions_inr", "Deductions", "80C, 80D, HRA, home loan interest")
                        Money(f, "carried_st_loss_inr", "Short-term capital loss carried forward", "Last ITR, Schedule CFL")
                        Money(f, "carried_lt_loss_inr", "Long-term capital loss carried forward", "Last ITR, Schedule CFL")
                        if (v != null) AppCard { Disclosure("Where to find these numbers") { Muted(v.str("income_where")) } }
                    }
                    Gear.STOCK -> {
                        SectionTitle("Crew · employer stock")
                        val rsu = f["has_rsu"].toBoolean()
                        ToggleRow("I get RSUs or ESPP from a US-listed employer", "The stock plan account is treated as sell only", rsu) {
                            f["has_rsu"] = it.toString()
                            if (!it) clearEvents(f)
                        }
                        if (rsu) OutlinedTextField(value = f["employer_ticker"].orEmpty(),
                            onValueChange = {
                                if (f["employer_ticker"] != it.trim().uppercase()) clearEvents(f)
                                f["employer_ticker"] = it.trim().uppercase()
                            }, label = { Text("Employer ticker") }, singleLine = true,
                            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
                        if (rsu) {
                            AppCard {
                                Disclosure("Upcoming events", subtitle = "Optional · from your grant and company notices") {
                                    NumberField(f["next_vest_shares"].orEmpty(), { f["next_vest_shares"] = it },
                                        "Net shares at next vest", help = "After withholding. Kept separate from holdings.")
                                    for ((k, label) in listOf("next_vest_date" to "Next vest", "earnings_date" to "Earnings date",
                                        "blackout_until" to "Trading restriction through")) {
                                        DateField(label, f[k].orEmpty(), { f[k] = it })
                                        if (!f[k].isNullOrBlank()) TextButton(onClick = { f[k] = "" }) { Text("Clear date") }
                                    }
                                    Muted("A date cannot confirm permission to trade. Update these details after each vest.")
                                }
                            }
                        }
                        SectionTitle("Stock risk limits")
                        Muted("Use one loss budget for a company or the two largest stocks falling together. Set a larger fall to test a stricter limit.")
                        NumberField(f["stock_budget_pct"].orEmpty(), { f["stock_budget_pct"] = it }, "Portfolio loss budget", suffix = "%", help = "1 to 15% of the invested portfolio")
                        NumberField(f["stock_stress_pct"].orEmpty(), { f["stock_stress_pct"] = it }, "Assumed stock fall in INR", suffix = "%", help = "20 to 100%. The review also tests larger historical declines.")
                    }
                }
                Mission(gear.quest)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

private fun clearEvents(f: MutableMap<String, String>) {
    for (key in listOf("next_vest_shares", "next_vest_date", "earnings_date", "blackout_until")) f[key] = ""
}

@Composable
private fun Money(f: MutableMap<String, String>, key: String, label: String, help: String?) {
    AmountField(f[key].orEmpty(), { f[key] = it }, label, help = help)
}

@Composable
fun ToggleRow(title: String, body: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (body != null) Muted(body)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
