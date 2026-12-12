package app.portfolioengine.ui.screens

import app.portfolioengine.ui.components.FlightStrip
import app.portfolioengine.ui.components.MissionButton
import app.portfolioengine.model.Quest
import app.portfolioengine.ui.components.AppTextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.engine.EngineResult
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.jsonOf
import app.portfolioengine.model.str
import app.portfolioengine.ui.Routes
import app.portfolioengine.ui.components.ActionBar
import app.portfolioengine.ui.components.AmountField
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.ChoiceRow
import app.portfolioengine.ui.components.DateField
import app.portfolioengine.ui.components.FeatureLabel
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.Horizon
import app.portfolioengine.ui.components.IconTile
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.OverviewColumn
import app.portfolioengine.ui.components.SectionTitle
import app.portfolioengine.ui.components.SubScreen
import java.time.LocalDate
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Every type the importer understands; the picker shows them all so nothing has to be renamed first. */
val IMPORT_MIME = arrayOf(
    "text/*", "application/pdf", "application/zip", "application/vnd.ms-excel", "application/csv",
    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "application/x-yaml", "application/yaml", "application/octet-stream",
)

/** First run: start from the app you already use. The other ways in sit below for people with no file. */
@Composable
fun OnboardingScreen(vm: MainViewModel, go: (String) -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            vm.importFiles(uris)
            go(Routes.IMPORT)
        }
    }
    OverviewColumn(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState())) {
        Spacer(Modifier.height(24.dp))
        Horizon {
            FeatureLabel("Portfolio Engine", Icons.Filled.PieChart)
            Text("Ready for launch?", style = MaterialTheme.typography.headlineMedium)
            Text("Add your investments to see your mix and whether a rebalance is worth the cost.", color = FeatureMuted)
        }
        Spacer(Modifier.height(16.dp))
        WayIn(Icons.Filled.UploadFile, "Import a file", "Use a statement, tradebook, holdings export or backup.") { picker.launch(IMPORT_MIME) }
        Spacer(Modifier.height(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            WayIn(Icons.Filled.Dashboard, "Try a sample mix", "Choose a starting allocation and amount to save as your portfolio.") { go(Routes.STARTER) }
            WayIn(Icons.Filled.Edit, "Add one holding", "Search a stock, ETF or mutual fund and enter what you paid.") { go(Routes.ADD) }
        }
        Spacer(Modifier.height(12.dp))
        FlightStrip()
        AppTextButton({ go(Routes.PROFILE) }) { Text("Profile & armour · insurance and income") }
        SectionTitle("Choose your broker")
        Muted("Get step-by-step directions for exporting your investments.")
        Spacer(Modifier.height(10.dp))
        SourceList { go(Routes.guide(it.id)) }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun WayIn(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    AppCard(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Muted(body)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A typical portfolio, an amount and a rough date: enough for a first check. */
@Composable
fun StarterScreen(vm: MainViewModel, onBack: () -> Unit) {
    var starters by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var picked by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var age by rememberSaveable { mutableStateOf("old") }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().minusMonths(18).toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        ((vm.call("starters") as? EngineResult.Ok)?.data as? JSONArray)?.let { a -> starters = (0 until a.length()).map { a.getJSONObject(it) } }
    }
    val amt = Fmt.parseAmount(amount)
    val apply: () -> Unit = {
                    busy = true
                    scope.launch {
                        when (val r = vm.call("apply_starter", jsonOf("id" to picked, "amount_inr" to amt, "buy_date" to date))) {
                            is EngineResult.Err -> {
                                error = r.message
                                busy = false
                            }
                            is EngineResult.Ok -> {
                                vm.holdingsChanged()
                                onBack()
                            }
                        }
                    }
                }
    SubScreen("Sample portfolio", onBack, actions = { MissionButton(Quest.WEIGHT) }, bottomBar = {
        ActionBar(if (busy) "Setting up" else "Use this portfolio", enabled = !busy && picked.isNotEmpty() && amt != null && amt > 0, error = error, onClick = apply)
    }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Muted("Pick the closest one. You can add, remove and correct holdings afterwards.")
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (s in starters) {
                    val on = picked == s.str("id")
                    AppCard(onClick = { picked = s.str("id") }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.str("title"), style = MaterialTheme.typography.titleMedium, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                                Muted(s.str("detail"))
                            }
                            androidx.compose.material3.RadioButton(selected = on, onClick = { picked = s.str("id") })
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            AmountField(amount, { amount = it }, "Roughly how much is it worth?", help = "For example 16 lakh")
            Spacer(Modifier.height(4.dp))
            Text("When did you buy most of it?", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(6.dp))
            ChoiceRow(listOf("old" to "Over a year ago", "new" to "Within the last year", "date" to "Pick a date"), age, {
                age = it
                if (it == "old") date = LocalDate.now().minusMonths(18).toString()
                if (it == "new") date = LocalDate.now().minusMonths(4).toString()
            })
            if (age == "date") {
                Spacer(Modifier.height(8.dp))
                DateField("Purchase date", date, { date = it })
            }
            Spacer(Modifier.height(6.dp))
            Muted("The date only decides long-term versus short-term tax. Units are worked out from that day's closing price.")
            Spacer(Modifier.height(32.dp))
        }
    }
}
