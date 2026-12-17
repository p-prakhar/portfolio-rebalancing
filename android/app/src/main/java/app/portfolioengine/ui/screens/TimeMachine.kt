package app.portfolioengine.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.portfolioengine.MainViewModel
import app.portfolioengine.TimeMachineState
import app.portfolioengine.model.Quest
import app.portfolioengine.model.Fmt
import app.portfolioengine.model.obj
import app.portfolioengine.ui.Routes
import app.portfolioengine.ui.components.*

@Composable
private fun Portal(running: Boolean) {
    val phase = remember { Animatable(0f) }
    LaunchedEffect(running) {
        if (running) phase.animateTo(360f, infiniteRepeatable(tween(16000, easing = LinearEasing)))
        else phase.animateTo(34f, tween(560))
    }
    Canvas(Modifier.fillMaxWidth().height(112.dp)) {
        val r = size.height * .46f
        val sky = listOf(Ice, StarGold, Color(0xFFF3ADFF), Color(0xFFA591FF))
        drawCircle(Brush.radialGradient(listOf(Ice.copy(.42f), Color.Transparent), center, r), r)
        for (i in 0..6) {
            rotate(phase.value + 23f * i) {
                val radius = r * (.16f + i * .133f)
                val p = center - Offset(radius, radius)
                val d = Size(radius * 2, radius * 2)
                drawCircle(sky[i % 4].copy(.23f), radius, style = Stroke(1.dp.toPx()))
                drawArc(sky[i % 4], 15f, 106f, false, p, d, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                drawArc(sky[i % 4], 190f, 68f, false, p, d, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                drawCircle(Color.White, 2.5.dp.toPx(), center + Offset(radius, 0f))
            }
        }
        drawCircle(Color.White, r * .1f)
        for (side in listOf(-1, 1)) {
            for (i in 0..6) {
                val p = center + Offset(side * (r + i * 6.dp.toPx()), (i % 4 - 1.5f) * 16.dp.toPx())
                drawLine(sky[i % 4].copy(.6f), p, p + Offset(side * (i + 1) * 5.dp.toPx(), i * 1.5f), 1.dp.toPx())
            }
        }
    }
}

@Composable
private fun Running(m: TimeMachineState) {
    Text(m.stage, style = MaterialTheme.typography.titleMedium)
    if (m.total > 0) {
        LinearProgressIndicator(progress = { m.done.toFloat() / m.total }, modifier = Modifier.fillMaxWidth(), color = Ice, trackColor = Ice.copy(.2f))
        Text("${m.done} of ${m.total} strategies complete", color = FeatureMuted, style = MaterialTheme.typography.bodyMedium)
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Ice, trackColor = Ice.copy(.2f))
    }
}

@Composable
fun TimeMachineDock(vm: MainViewModel, go: (String) -> Unit, enabled: Boolean) {
    val m by vm.machine.collectAsStateWithLifecycle()
    NightSky(tint = Ice) {
        Portal(m.running)
        Text("01  /  YOUR HOLDINGS", color = StarGold, style = MaterialTheme.typography.labelLarge)
        Text("12-month replay", style = MaterialTheme.typography.headlineSmall)
        Text("Follow each simulated decision and see its impact against holding still.", color = FeatureMuted)
        FilledTonalButton(onClick = { go(Routes.STRATEGY_REPLAY) }, modifier = Modifier.fillMaxWidth(), enabled = enabled) {
            Text("Replay my strategy")
        }
        HorizontalDivider(color = FeatureMuted.copy(.25f), modifier = Modifier.padding(vertical = 4.dp))
        val snapshot by vm.state.collectAsStateWithLifecycle()
        if (snapshot.check.obj("concentration") != null) {
            Text("Stock concentration", style = MaterialTheme.typography.titleMedium)
            Text("Compare holding, staged sales and diversification over the past year.", color = FeatureMuted)
            FilledTonalButton(onClick = { go(Routes.STOCK_REPLAY) }, modifier = Modifier.fillMaxWidth(), enabled = enabled) {
                Text("Replay stock scenarios")
            }
            HorizontalDivider(color = FeatureMuted.copy(.25f), modifier = Modifier.padding(vertical = 4.dp))
        }
        Text("02  /  MODEL PORTFOLIO", color = Ice, style = MaterialTheme.typography.labelLarge)
        Text("10-year backtest", style = MaterialTheme.typography.headlineSmall)
        Text("Start with ₹10 lakh in Nifty. Compare strategies against holding over a decade and rolling three-year windows.", color = FeatureMuted)
        when {
            m.running -> Running(m)
            m.error != null -> Text("Last run failed. Open to retry.", color = StarGold)
            m.end.isNotEmpty() -> Text("Saved · through ${prettyDate(m.end)}", color = Ice)
            else -> Text("First run needs internet. Reopen saved results offline.", color = FeatureMuted, style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = { go(Routes.BACKTEST) }, enabled = enabled, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Ice, contentColor = OrbitInk)) {
            Text(when {
                m.running -> "View progress"
                m.path.isNotEmpty() -> "View saved backtest"
                else -> "Open 10-year backtest"
            })
        }
    }
}

@Composable
fun BacktestScreen(vm: MainViewModel, onBack: () -> Unit) {
    val m by vm.machine.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.openTimeMachine() }
    if (m.path.isNotEmpty()) {
        key(m.revision) {
            WebScreen(m.path, "Time Machine · 10 years", false, onBack) {
                Column(Modifier.fillMaxWidth().heightIn(max = 128.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Muted("Saved · through ${prettyDate(m.end)}", Modifier.weight(1f))
                        AppTextButton({ vm.openTimeMachine(true) }, enabled = !m.running) { Text(if (m.running) "Running…" else "Refresh") }
                    }
                    if (m.running) {
                        Muted(m.stage + if (m.total > 0) " · ${m.done}/${m.total}" else "")
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (m.error != null) Text("Couldn’t refresh. ${m.error}", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        return
    }
    SubScreen("Time Machine · 10 years", onBack, actions = { MissionButton(Quest.DECADE) }) { pad ->
        OverviewColumn(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(10.dp))
            NightSky {
                Portal(m.running)
                if (m.error == null) {
                    Text("10-year backtest", style = MaterialTheme.typography.headlineSmall)
                    Running(m)
                    Text("You can use other screens. Come back to Lab for the result while the app is running.", color = FeatureMuted)
                    FilledTonalButton(onClick = onBack) { Text("Continue in Lab") }
                } else {
                    Text("Backtest unavailable", style = MaterialTheme.typography.titleLarge)
                    Text(m.error.orEmpty())
                    FilledTonalButton(onClick = { vm.openTimeMachine(true) }) { Text("Try again") }
                }
            }
            if (m.samples.isNotEmpty()) {
                SectionTitle("First results · model portfolio")
                Muted("Annual return after tax and biggest fall. Rolling tests and data checks are still in progress.")
                Spacer(Modifier.height(8.dp))
                AppCard {
                    for ((i, row) in m.samples.withIndex()) {
                        if (i > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp))
                        Text(row.name, style = MaterialTheme.typography.titleMedium)
                        Muted("Return ${Fmt.pct(row.annual)}   /   Fall ${Fmt.pct(row.fall)}")
                    }
                }
            }
            if (LocalFlight.current.visible) {
                SectionTitle("Practice in the meantime")
                Mission(Quest.DECADE)
                Mission(Quest.WINDOW)
                Mission(Quest.FALL)
            }
        }
    }
}
