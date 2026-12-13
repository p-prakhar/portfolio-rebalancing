package app.portfolioengine.ui.components

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.portfolioengine.model.FlightLog
import app.portfolioengine.model.Quest
import app.portfolioengine.model.Sector
import kotlin.math.roundToInt

class Expedition(private val prefs: SharedPreferences) {
    var log by mutableStateOf(FlightLog.read(prefs.getStringSet("stars", null).orEmpty()))
        private set
    var suit by mutableIntStateOf(prefs.getInt("suit", 0).coerceIn(0, log.level - 1))
        private set
    var name by mutableStateOf(prefs.getString("pilot", null) ?: "Nova")
        private set
    var showing by mutableStateOf(false)
    var quest by mutableStateOf<Quest?>(null)
    var dressing by mutableStateOf(false)
    var visible by mutableStateOf(prefs.getBoolean("visible", true))
        private set
    val paint get() = Suits[suit].second

    fun show(q: Quest? = null, wardrobe: Boolean = false) {
        quest = q
        dressing = wardrobe
        showing = true
    }
    fun setGame(enabled: Boolean) {
        visible = enabled
        prefs.edit().putBoolean("visible", enabled).apply()
    }
    fun dress(alias: String, index: Int) {
        if (index !in 0 until log.level) return
        name = alias.trim().ifEmpty { "Nova" }
        suit = index
        prefs.edit().putString("pilot", name).putInt("suit", suit).apply()
        showing = false
    }
    fun win(q: Quest) {
        if (q in log.stars) return
        log = log.solve(q)
        prefs.edit().putStringSet("stars", log.stars.map { it.name }.toSet()).apply()
    }
}

val LocalFlight = staticCompositionLocalOf<Expedition> { error("Expedition missing") }

@Composable
fun FlightHost(content: @Composable () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val game = remember(ctx) { Expedition(ctx.getSharedPreferences("expedition", Context.MODE_PRIVATE)) }
    CompositionLocalProvider(LocalFlight provides game) {
        content()
        if (game.showing) {
            val q = game.quest
            Dialog(onDismissRequest = { game.showing = false }) {
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column(Modifier.fillMaxWidth().animateContentSize()) {
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (game.dressing) "Pilot locker" else if (q == null) "Star map" else q.sector.title,
                                Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                            if (q != null || game.dressing) IconButton(onClick = { game.show() }) {
                                Icon(Icons.Filled.Map, "All missions")
                            }
                            IconButton(onClick = { game.showing = false }) { Icon(Icons.Filled.Close, "Close") }
                        }
                        key(q, game.dressing) {
                            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                when {
                                    game.dressing -> Locker(game)
                                    q == null -> StarMap(game)
                                    else -> Challenge(game, q)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compact route into the map. The four lights always describe progress to the next rank. */
@Composable
fun RankMeter(log: FlightLog) {
    val filled = if (log.next() == null) 4 else log.stars.size % 4
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(4) { i ->
            val alpha by animateFloatAsState(if (i < filled) 1f else .2f, label = "rank light")
            Box(Modifier.weight(1f).height(6.dp).background(StarGold.copy(alpha), CircleShape))
        }
    }
}

@Composable
fun PilotCard(profile: Boolean = false) {
    val game = LocalFlight.current
    if (!game.visible) return
    val log = game.log
    NightSky(tint = game.paint) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Customise pilot") { game.show(wardrobe = true) },
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("LV ${log.level}   /   ${log.rank.uppercase()}", color = game.paint, style = MaterialTheme.typography.labelLarge)
                Text(game.name, style = MaterialTheme.typography.headlineSmall)
                Text("${log.xp} XP   ·   ${log.stars.size} of ${Quest.entries.size} stars", color = FeatureMuted, style = MaterialTheme.typography.bodyMedium)
                RankMeter(log)
            }
            Box {
                Pilot(Modifier.size(100.dp), game.paint)
                Icon(Icons.Filled.Edit, null, Modifier.align(Alignment.BottomEnd).size(22.dp), tint = Color.White)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (sector in Sector.entries) {
                val won = log.earned(sector)
                val label = if (won) "Earned ${sector.badge}" else "Find ${sector.badge}"
                Box(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClickLabel = label) { game.show(log.next(sector)) }
                    .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                    Patch(sector, Modifier.padding(2.dp).size(36.dp), won)
                }
            }
        }
        Button(onClick = { game.show() }, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = game.paint, contentColor = OrbitInk)) {
            Text(if (profile) "View missions & badges" else "Explore star map")
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
fun FlightStrip() {
    val game = LocalFlight.current
    if (!game.visible) return
    val log = game.log
    Surface(onClick = { game.show() }, shape = RoundedCornerShape(22.dp), color = OrbitInk, contentColor = Color.White) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Pilot(Modifier.size(62.dp), game.paint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("Lv ${log.level} · ${log.rank}   /   ${log.xp} XP", style = MaterialTheme.typography.labelLarge, color = game.paint)
                RankMeter(log)
                Text(if (log.next() == null) "All badges earned" else "Star map  ·  ${log.stars.size} / ${Quest.entries.size}", style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.Filled.Map, "Open missions", tint = StarGold)
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
fun MissionButton(q: Quest) {
    val game = LocalFlight.current
    if (game.visible) {
        val done = q in game.log.stars
        IconButton(onClick = { game.show(q) }, modifier = Modifier.semantics {
            contentDescription = "${q.title} mission, " + if (done) "completed" else "25 XP"
        }) { Patch(q.sector, Modifier.size(35.dp), earned = !done || game.log.earned(q.sector)) }
    }
}

@Composable
fun Mission(q: Quest, label: String = q.title) {
    val game = LocalFlight.current
    if (!game.visible) return
    val done = q in game.log.stars
    val colors = MaterialTheme.colorScheme
    Surface(onClick = { game.show(q) }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        shape = RoundedCornerShape(18.dp), color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Patch(q.sector, Modifier.size(42.dp))
            Column(Modifier.weight(1f)) {
                Text(if (done) "MISSION COMPLETE" else "SIDE QUEST", style = MaterialTheme.typography.labelSmall)
                Text(label, style = MaterialTheme.typography.titleMedium)
            }
            if (done) Icon(Icons.Filled.CheckCircle, "Play again")
            else Text("+25 XP", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun StarMap(game: Expedition) {
    val log = game.log
    NightSky(tint = game.paint) {
        Text("${log.stars.size} / ${Quest.entries.size} stars", style = MaterialTheme.typography.headlineSmall)
        RankMeter(log)
        Text(if (log.next() == null) "All six badges are yours. Play any mission again." else
            "Four stars unlock a suit. Clear a sector to collect its badge.", color = FeatureMuted)
        val q = log.next()
        if (q != null) Button(onClick = { game.show(q) }, colors = ButtonDefaults.buttonColors(containerColor = StarGold, contentColor = OrbitInk)) {
            Text("Next · ${q.title}")
        }
    }
    for (sector in Sector.entries) {
        val missions = Quest.entries.filter { it.sector == sector }
        val n = missions.count { it in log.stars }
        val won = log.earned(sector)
        Surface(shape = RoundedCornerShape(20.dp), color = OrbitInk, contentColor = Color.White) {
            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Patch(sector, Modifier.size(42.dp), won)
                    Column(Modifier.weight(1f)) {
                        Text(sector.title, style = MaterialTheme.typography.titleMedium)
                        Text((if (won) "Earned · " else "Badge · ") + sector.badge, color = sector.tint, style = MaterialTheme.typography.labelMedium)
                    }
                    Text("$n/4", style = MaterialTheme.typography.labelLarge)
                }
                Box(Modifier.fillMaxWidth().height(76.dp)) {
                    Canvas(Modifier.matchParentSize()) {
                        val d = size.width / 4
                        fun node(i: Int) = Offset(d * (i + .5f), (if (i % 2 == 0) 48 else 28).dp.toPx())
                        repeat(3) { i ->
                            val lit = missions[i] in log.stars && missions[i + 1] in log.stars
                            drawLine(sector.tint.copy(if (lit) .95f else .3f), node(i), node(i+1), 2.dp.toPx(), StrokeCap.Round)
                        }
                    }
                    Row {
                        missions.forEachIndexed { i, q ->
                            val done = q in log.stars
                            val active = q == log.next(sector)
                            Column(Modifier.weight(1f).padding(top = if (i % 2 == 0) 24.dp else 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                IconButton(onClick = { game.show(q) }, modifier = Modifier.semantics {
                                    contentDescription = q.title + if (done) ", completed" else ", play for 25 XP"
                                }) {
                                    Box(Modifier.size(36.dp).background(if (done) sector.tint else OrbitInk, CircleShape)
                                        .border(if (active) 3.dp else 1.dp, sector.tint, CircleShape), contentAlignment = Alignment.Center) {
                                        if (done) Icon(Icons.Filled.Star, null, tint = OrbitInk)
                                        else Text("${i + 1}", color = sector.tint, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
                val next = log.next(sector)
                if (next != null) TextButton(onClick = { game.show(next) }, modifier = Modifier.fillMaxWidth()) {
                    Text("${next.title}  →", color = sector.tint)
                }
            }
        }
    }
    Muted("Every star is earned once by solving a challenge. Your pilot and progress stay on this device, outside portfolio backups.")
    AppTextButton(onClick = { game.show(wardrobe = true) }) { Text("Customise my pilot") }
}

@Composable
private fun Locker(game: Expedition) {
    var index by remember { mutableIntStateOf(game.suit) }
    var alias by remember { mutableStateOf(game.name) }
    NightSky(tint = Suits[index].second) {
        Pilot(Modifier.align(Alignment.CenterHorizontally).size(136.dp), Suits[index].second)
        Text("${Suits[index].first} suit", Modifier.align(Alignment.CenterHorizontally), style = MaterialTheme.typography.titleMedium)
    }
    OutlinedTextField(alias, { alias = it.take(18) }, modifier = Modifier.fillMaxWidth(), label = { Text("Pilot name") }, singleLine = true)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Suits.forEachIndexed { i, (label, color) ->
            val open = i < game.log.level
            IconButton(onClick = { index = i }, enabled = open, modifier = Modifier.semantics {
                contentDescription = "$label, level ${i+1}"
                selected = i == index
            }) {
                Box(Modifier.size(38.dp).background(color, CircleShape).border(1.dp, OrbitInk.copy(.3f), CircleShape), contentAlignment = Alignment.Center) {
                    if (!open) Icon(Icons.Filled.Lock, null, tint = OrbitInk, modifier = Modifier.size(18.dp))
                    else if (index == i) Icon(Icons.Filled.Check, null, tint = OrbitInk)
                }
            }
        }
    }
    if (game.log.level < Suits.size) Muted("${Suits[game.log.level].first} unlocks at ${game.log.level * 100} XP.")
    AppButton({ game.dress(alias, index) }, Modifier.fillMaxWidth()) { Text("Equip pilot") }
}

@Composable
private fun Challenge(game: Expedition, q: Quest) {
    val before = remember { game.log }
    var solved by remember { mutableStateOf(false) }
    var missed by remember { mutableStateOf(false) }
    var dial by remember { mutableIntStateOf(0) }
    val review = q in before.stars
    fun answer(correct: Boolean) {
        missed = !correct
        if (correct) {
            game.win(q)
            solved = true
        }
    }
    if (solved) {
        val log = game.log
        val promoted = log.level > before.level
        NightSky(tint = q.sector.tint) {
            Pilot(Modifier.align(Alignment.CenterHorizontally).size(110.dp), game.paint, true)
            Text(when {
                review -> "Practice complete"
                promoted -> "Level ${log.level} · ${log.rank}"
                else -> "Star collected!"
            }, style = MaterialTheme.typography.headlineSmall)
            Text((if (review) "" else "+25 XP   /   ") + "${log.xp} XP", color = StarGold)
            RankMeter(log)
            if (!review && log.earned(q.sector)) Text("Badge earned · ${q.sector.badge}", color = q.sector.tint)
        }
        Text(q.answer, style = MaterialTheme.typography.titleLarge)
        Text(q.explanation)
        if (promoted) AppButton({ game.show(wardrobe = true) }, Modifier.fillMaxWidth()) {
            Text("Try the ${Suits[log.level - 1].first} suit")
        }
        val next = log.next(q.sector) ?: log.next()
        if (next != null) AppTextButton({ game.show(next) }) { Text("Next · ${next.title} →") }
        AppTextButton({ game.showing = false }) { Text("Return to portfolio") }
    } else {
        NightSky(tint = q.sector.tint) {
            Patch(q.sector, Modifier.size(48.dp))
            Text(if (review) "PRACTICE" else "MISSION  /  +25 XP", style = MaterialTheme.typography.labelLarge, color = StarGold)
            Text(q.title, style = MaterialTheme.typography.titleLarge)
            Text(q.question)
        }
        if (q.dial == null) {
            val options = remember { listOf(q.answer, q.alternative).shuffled() }
            for (option in options) OutlinedButton(onClick = { answer(option == q.answer) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(option)
            }
        } else {
            val months = q == Quest.CASH
            Text("$dial${q.unit}", style = MaterialTheme.typography.headlineMedium)
            Slider(value = dial.toFloat(), onValueChange = { dial = it.roundToInt() },
                valueRange = 0f..(if (months) 12f else 100f), steps = if (months) 11 else 19)
            AppButton({ answer(dial == q.dial) }, Modifier.fillMaxWidth()) { Text("Check answer") }
        }
        if (missed) Text(q.explanation + " Try again.", Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
    }
}
