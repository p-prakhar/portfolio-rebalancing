package app.portfolioengine.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.portfolioengine.MainViewModel
import app.portfolioengine.UiState
import app.portfolioengine.engine.EngineResult
import app.portfolioengine.model.bool
import app.portfolioengine.model.int
import app.portfolioengine.model.jsonOf
import app.portfolioengine.model.obj
import app.portfolioengine.model.objects
import app.portfolioengine.model.str
import app.portfolioengine.ui.Routes
import app.portfolioengine.ui.components.AppButton
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.AppTextButton
import app.portfolioengine.ui.components.Disclosure
import app.portfolioengine.ui.components.FeatureLabel
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.FeaturePanel
import app.portfolioengine.ui.components.IconTile
import app.portfolioengine.ui.components.GuideNote
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.OverviewColumn
import app.portfolioengine.ui.components.OverviewHeader
import app.portfolioengine.ui.components.SectionTitle
import app.portfolioengine.ui.components.SubScreen
import java.io.File
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
private fun LinkRow(title: String, body: String, busy: Boolean = false, enabled: Boolean = true, icon: ImageVector? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled && !busy, onClick = onClick).padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            IconTile(icon)
            Spacer(Modifier.size(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Muted(body)
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Rule() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

/** Account, settings and local data. */
@Composable
fun MoreTab(vm: MainViewModel, state: UiState, go: (String) -> Unit, openLab: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirmReset by remember { mutableStateOf(false) }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importFiles(listOf(uri))
            go(Routes.IMPORT)
        }
    }
    OverviewColumn(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        OverviewHeader("More")

        AppCard {
            LinkRow("Profile and income", if (state.hasProfile) "Age, risk appetite, tax slab, safety net" else "Set your risk preferences and improve tax estimates.", icon = Icons.Filled.Person) { go(Routes.PROFILE) }
            Rule()
            LinkRow("Fixed deposits", "After-tax yield and the cost of breaking early", icon = Icons.Filled.AccountBalance) { go(Routes.DEPOSITS) }
            Rule()
            LinkRow("Other assets", "EPF, PPF, NPS, gold, property, savings", icon = Icons.Filled.Savings) { go(Routes.OTHERS) }
        }
        SectionTitle("Reports and strategy")
        AppCard {
            LinkRow("Strategy lab", "Backtests, replays and reports", icon = Icons.Filled.Science, onClick = openLab)
            Rule()
            LinkRow("Strategy and settings", "How the engine decides, and the daily check", icon = Icons.Filled.Tune) { go(Routes.SETTINGS) }
        }
        SectionTitle("Your data")
        AppCard {
            LinkRow("Save a backup", "A zip of your holdings, profile and deposits to keep or move to another phone") {
                scope.launch {
                    val f = vm.exportBackup() ?: return@launch
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
                    val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(Intent.createChooser(send, "Save backup"))
                }
            }
            Rule()
            LinkRow("Restore a backup", "Pick a backup zip, or a holdings.yaml from the engine on your computer") { restore.launch(arrayOf("application/zip", "application/x-yaml", "application/yaml", "application/octet-stream", "text/*")) }
            Rule()
            LinkRow("Start over", "Remove all holdings and begin again. Your profile stays.") { confirmReset = true }
        }
        Spacer(Modifier.height(16.dp))
        Muted("Everything stays on this phone. The app only goes online for market prices and fund NAVs. It gives decision support and never places orders. Tax rules change with each Budget: check with a CA before acting.")
        Spacer(Modifier.height(24.dp))
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Start over?") },
            text = { Text("This removes every holding from the app. Save a backup first if you may want them back.") },
            confirmButton = {
                AppTextButton(onClick = {
                    confirmReset = false
                    vm.mutate("clear_holdings")
                }) { Text("Remove holdings") }
            },
            dismissButton = { AppTextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LabTab(vm: MainViewModel, go: (String) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var kinds by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var busy by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        loading = true
        when (val result = vm.call("report_kinds")) {
            is EngineResult.Ok -> (result.data as? JSONArray)?.let { a ->
                kinds = (0 until a.length()).map { a.getJSONObject(it) }
            }
            is EngineResult.Err -> vm.say(result.message)
        }
        loading = false
    }
    fun run(id: String, fn: String, scripts: Boolean, vararg args: Any?) {
        if (busy != null) return
        busy = id
        scope.launch {
            when (val r = vm.call(fn, *args)) {
                is EngineResult.Err -> vm.say(r.message)
                is EngineResult.Ok -> go(Routes.web(r.obj.str("path"), r.obj.str("title", "Full report"), scripts))
            }
            busy = null
        }
    }
    OverviewColumn(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        OverviewHeader("Strategy lab")
        FeaturePanel {
            FeatureLabel("Your holdings", Icons.Filled.History)
            Text("12-month replay", style = MaterialTheme.typography.headlineSmall)
            Text("Follow each decision and compare the result with leaving your portfolio alone.", color = FeatureMuted)
            androidx.compose.material3.FilledTonalButton(
                onClick = { go(Routes.STRATEGY_REPLAY) }, enabled = busy == null,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Replay my strategy") }
        }
        Spacer(Modifier.height(12.dp))
        AppCard {
            IconTile(Icons.Filled.Insights)
            Spacer(Modifier.height(10.dp))
            Text("10-year strategy backtest", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Muted("Start with ₹10 lakh in Nifty. Compare strategies against buy and hold over a decade and rolling three-year periods.")
            Spacer(Modifier.height(12.dp))
            AppButton(onClick = { go(Routes.BACKTEST) }, enabled = busy == null, modifier = Modifier.fillMaxWidth()) {
                Text("Run 10-year backtest")
            }
            Spacer(Modifier.height(6.dp))
            Muted("Needs internet. The first run can take several minutes.")
        }
        SectionTitle("Reports")
        val hasSignal = state.check.obj("crash").obj("assess").int("level") > 0
        if (busy == null) {
            if (hasSignal) {
                GuideNote("What would an exit cost?",
                    "The last check flagged market stress. Compare the two drills before drawing conclusions.",
                    "Simulate an exit") { run("crash", "report", false, "crash") }
            } else {
                GuideNote("What if the market turns?",
                    "Pick an asset you own. Switch between base, bear and bull to see how the assumptions change the outcome.",
                    "Explore scenarios") { run("asset_classes", "report", false, "asset_classes") }
            }
        } else {
            AppCard {
                Text("Preparing your report", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                Muted("Stay here while I build the comparisons. Your holdings stay unchanged.")
            }
        }
        Spacer(Modifier.height(12.dp))
        AppCard {
            LinkRow("Full interactive report", "Explore the plan, drift slider and market signals.", busy == "full", enabled = busy == null) {
                run("full", "full_report", true, false, false)
            }
            for (k in kinds.filterNot { it.str("id") == "validation" }) {
                Rule()
                val id = k.str("id")
                LinkRow(k.str("title"), k.str("detail") + if (k.bool("online")) " Needs internet." else "", busy == id, enabled = busy == null) {
                    run(id, "report", false, id)
                }
            }
            if (loading) Muted("Loading more reports…")
            else if (kinds.isEmpty()) AppTextButton(onClick = { attempt++ }) { Text("Retry loading reports") }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
fun BacktestScreen(vm: MainViewModel, onBack: () -> Unit) {
    var result by remember { mutableStateOf<EngineResult?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(attempt) {
        result = vm.call("report", "validation")
    }
    val response = result
    if (response is EngineResult.Ok) {
        WebScreen(path = response.obj.str("path"), title = response.obj.str("title", "10-year backtest"),
            scripts = false, onBack = onBack, fragment = "")
        return
    }
    SubScreen("10-year backtest", onBack) { pad ->
        OverviewColumn(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(16.dp))
            AppCard {
                if (response is EngineResult.Err) {
                    Text("Backtest unavailable", style = MaterialTheme.typography.titleLarge)
                    Muted(response.message)
                    AppTextButton(onClick = { result = null; attempt++ }) { Text("Try again") }
                } else {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text("Comparing strategies", style = MaterialTheme.typography.titleLarge)
                    Muted("Keep this screen open while the backtest runs. Fetching ten years of prices can take a few minutes.")
                }
            }
        }
    }
}

@Composable
private fun ReplayLink(replay: () -> Unit) {
    LinkRow("Test strategy in the last 12 months", "Replay your current strategy and see every step and its impact.", onClick = replay)
}

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit, replay: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val s = state.settings
    val notify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    SubScreen("Strategy and settings", onBack) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            SectionTitle("Daily check")
            AppCard {
                ToggleRow("Check once a day", "Runs in the background and notifies you only when a rebalance looks worth it or a waiting trade should be placed", state.dailyCheck) {
                    vm.setDailyCheck(it)
                    if (it && android.os.Build.VERSION.SDK_INT >= 33) notify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            SectionTitle("How trades are timed")
            AppCard {
                ToggleRow("Show historical timing comparison", "Replay the secretary rule on recent daily closes for each planned trade. Your recommendation is available immediately.", s.str("execution", "secretary") == "secretary") {
                    vm.saveSettings(jsonOf("execution" to if (it) "secretary" else "immediate"))
                }
                Rule()
                ToggleRow("Let the crash guard cut risk", "Off by default: in 10 years of data it lowered returns. Its warnings show either way.", s.bool("crash_enabled")) {
                    vm.saveSettings(jsonOf("crash_enabled" to it))
                }
            }
            SectionTitle("Strategy")
            AppCard {
                val all = s.objects("policies")
                val current = s.str("policy")
                // the three most people want, plus whichever is selected; the rest stay one tap away
                val front = all.filterIndexed { i, p -> i < 3 || p.str("id") == current }
                front.forEachIndexed { i, p ->
                    if (i > 0) Rule()
                    PolicyRow(p, current) { vm.saveSettings(jsonOf("policy" to it)) }
                }
                val rest = all - front.toSet()
                if (rest.isNotEmpty()) {
                    Rule()
                    Disclosure("More strategies", subtitle = "${rest.size} others the engine can run") {
                        rest.forEach { p -> PolicyRow(p, current) { vm.saveSettings(jsonOf("policy" to it)) } }
                    }
                }
                Rule()
                ReplayLink(replay)
            }
            Spacer(Modifier.height(8.dp))
            Muted("Changing the strategy changes the plan, not your holdings. Open Lab → 10-year strategy backtest to compare strategies.")
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun PolicyRow(p: JSONObject, current: String, pick: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { pick(p.str("id")) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = current == p.str("id"), onClick = { pick(p.str("id")) })
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(p.str("name"), style = MaterialTheme.typography.bodyLarge)
            Muted(p.str("detail"))
        }
    }
}
