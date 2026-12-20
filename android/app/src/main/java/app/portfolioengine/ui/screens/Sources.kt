package app.portfolioengine.ui.screens

import app.portfolioengine.ui.components.MissionButton
import app.portfolioengine.model.Quest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import app.portfolioengine.MainViewModel
import app.portfolioengine.ui.Routes
import app.portfolioengine.ui.components.ActionBar
import app.portfolioengine.ui.components.AppCard
import app.portfolioengine.ui.components.Disclosure
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.components.SectionTitle
import app.portfolioengine.ui.components.SubScreen

/** What the main button on a guide does once the steps are done. */
enum class SourceAction { FILE, FUND, TYPED }

/**
 * One place people keep investments, and the shortest way to get it into the app from a phone.
 * Steps are written for a phone browser. Broker menus move, so each step names the words to look for.
 */
data class Source(
    val id: String,
    val name: String,
    val sub: String,
    val steps: List<String>,
    val url: String? = null,
    val urlLabel: String? = null,
    val note: String? = null,
    val action: SourceAction = SourceAction.FILE,
    val actionLabel: String = "I have the file, choose it",
)

val SOURCES = listOf(
    Source(
        "zerodha", "Zerodha", "Kite and Console",
        listOf(
            "Open the Kite app and tap the Profile tab at the bottom right.",
            "Under Console, tap Tradebook. Console opens in your browser; sign in with your Kite login if it asks.",
            "Pick Equity and a date range, then download the CSV.",
            "Console gives about one financial year at a time. Repeat for each year you bought in.",
            "Come back here and choose all the files together.",
        ),
        url = "https://console.zerodha.com/reports/tradebook", urlLabel = "Open Console in the browser",
        note = "In a hurry? The Portfolio link under Console, then Holdings, then Download gives one file. It has no purchase dates, so you will be asked roughly when you bought.",
    ),
    Source(
        "groww", "Groww", "Stocks and ETFs",
        listOf(
            "Open the Groww app, tap your profile picture, then Reports.",
            "Under Transactions, open the stock order history. Choose a date range from your first trade and tap Download.",
            "If the report is protected, enter your uppercase PAN as the file password on this phone.",
            "Come back here and choose the downloaded Excel file.",
        ),
        url = "https://groww.in", urlLabel = "Open Groww on the web",
        note = "The stock holdings statement also works. For funds, choose Groww mutual funds from the broker list.",
    ),
    Source(
        "groww_mf", "Groww mutual funds", "SIPs, purchases and redemptions, or current holdings",
        listOf(
            "In Groww, open your profile and tap Reports & statements.",
            "Under Transactions, choose the mutual fund order history. Start at your first purchase so each SIP and redemption has its date.",
            "For a snapshot, choose the mutual fund holdings statement under Holdings. You can estimate missing purchase dates.",
            "Download the Excel file or save the email attachment. Choose it below, then check the plan, units and invested amount for each fund.",
        ),
        url = "https://groww.in", urlLabel = "Open Groww",
        actionLabel = "Choose a fund statement",
        note = "If prompted, use the statement password, usually your PAN in capitals. The file stays on your phone. Matching uses the public AMFI list and needs internet the first time.",
    ),
    Source(
        "upstox", "Upstox", "Stocks and ETFs",
        listOf(
            "Open the Upstox app and tap the Profile tab, then My account, then Reports.",
            "Tap Trade report, then Filters. Pick the segment and a financial year, and tap Get Report.",
            "Download it, or have it sent to your email. Repeat for each financial year you bought in.",
            "Come back here and choose all the files together.",
        ),
        url = "https://account.upstox.com/reports/trade", urlLabel = "Open Upstox reports in the browser",
        note = "The same trade reports are on the website if you prefer. The Profit and Loss report in the Upstox app (Reports, then Profit and Loss, Realised) only lists what you sold, so it cannot show what you still hold. A holdings download from Portfolio also works.",
    ),
    Source(
        "angel", "Angel One", "Trade history and holding statement",
        listOf(
            "Open the Angel One app and go to the Account section.",
            "Tap Trades and charges, then Download trade history for the full period.",
            "If you only want what you hold now: Portfolio, then Equity, then download the holding statement as Excel.",
            "Come back here and choose the downloaded file.",
        ),
        note = "The trade history has dates, so tax is exact. The holding statement has none, so you will be asked roughly when you bought.",
    ),
    Source(
        "dhan", "Dhan", "Journal reports",
        listOf(
            "Open the Dhan app, tap the profile icon at the top left, then All Statements.",
            "Open All Exchange Transactions (Past Trades) and set the dates from your first trade. If there is no download there, the same report is under Journal on the Dhan website.",
            "For what you hold now, open Holdings Summary there and download it as CSV or Excel. In the app it can be emailed to you.",
            "Come back here and choose the downloaded file.",
        ),
        url = "https://dhan.co", urlLabel = "Open Dhan",
    ),
    Source(
        "broker", "Another Indian broker", "ICICI Direct, HDFC Securities, Sharekhan and others",
        listOf(
            "Sign in on the broker's website. Most keep downloads there, not in the app.",
            "ICICI Direct: Stocks, then Trade Book. HDFC Securities: Reports, then Trade Details under Equity Reports, then Export to Excel. Others: look for Reports or Statements, then trade history or transaction statement.",
            "Pick the full period and download as CSV or Excel. A holdings download also works.",
            "Come back here and choose the downloaded file.",
        ),
        note = "Any table with symbol, date, buy or sell, quantity and price is understood. If the app cannot read yours, type the holdings instead: it takes a line each.",
    ),
    Source(
        "funds", "Add a mutual fund by hand", "Any fund house, Coin, Kuvera or a distributor",
        listOf(
            "Open your fund app or latest statement and note each fund's name, what you put in, and roughly when.",
            "Tap the button below and search the fund by name.",
            "Enter the amount and date. Units are worked out from that day's NAV.",
            "Repeat for each fund. A SIP can go in as one line with its middle date to begin with.",
        ),
        note = "The CAS statement PDF cannot be read on the phone yet. It can be read by the engine on a computer, and the result moved here as a backup file.",
        action = SourceAction.FUND, actionLabel = "Add a fund",
    ),
    Source(
        "etrade", "E*TRADE stock plan", "RSUs and ESPP from an employer",
        listOf(
            "Open etrade.com in your browser and sign in. The download is on the website, not in the app.",
            "Go to At Work, then My Account, then Benefit History.",
            "Tap Download, then Download Expanded. You get one Excel file with both RSUs and ESPP.",
            "Come back here and choose it. Shares already sold are worked out from the file.",
        ),
        url = "https://us.etrade.com", urlLabel = "Open E*TRADE",
    ),
    Source(
        "us", "A US broker", "Interactive Brokers, Vested, INDmoney and others",
        listOf(
            "Sign in on the broker's website or app and find Reports, Statements or Activity.",
            "Vested: on the website, Profile, then Transactions, then Download. Interactive Brokers: Performance and Reports, then Flex Queries or Activity statements, as CSV.",
            "Export your trades for the full period, with symbol, date, buy or sell, quantity and price.",
            "Come back here and choose the file. Dollar prices are converted to rupees at each day's rate.",
        ),
    ),
    Source(
        "computer", "The engine on my computer", "Move what is already set up",
        listOf(
            "On the computer, find config/holdings.yaml in the engine folder.",
            "Send it to this phone any way you like: mail, a cloud drive or a cable.",
            "Choose it here. It replaces what is in the app.",
        ),
    ),
    Source(
        "none", "No statement, I know what I hold", "Type it in a minute",
        listOf(
            "Write one holding per line: the symbol, then either quantity and price or just the amount.",
            "Add the date if you know it. For example: NIFTYBEES 5 lakh 14/08/2024",
            "You see exactly what will be added before anything is saved.",
        ),
        action = SourceAction.TYPED, actionLabel = "Type my holdings",
    ),
)

/** The app list people pick from. Recognising your own broker is quicker than reading about file types. */
@Composable
fun SourceList(open: (Source) -> Unit) {
    AppCard {
        SOURCES.forEachIndexed { i, s ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open(s) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, style = MaterialTheme.typography.bodyLarge)
                    Muted(s.sub)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The same list after first run, from the add sheet. */
@Composable
fun SourcesScreen(go: (String) -> Unit, onBack: () -> Unit) {
    SubScreen("Import from an app", onBack, actions = { MissionButton(Quest.IMPORT) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            Muted("Pick where the investments are to see the steps.")
            Spacer(Modifier.height(12.dp))
            SourceList { go(Routes.guide(it.id)) }
            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
fun NumberedSteps(steps: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        steps.forEachIndexed { i, step ->
            Row {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(28.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text("${i + 1}", style = MaterialTheme.typography.labelLarge) }
                }
                Spacer(Modifier.width(12.dp))
                Text(step, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(top = 2.dp))
            }
        }
    }
}

/** Steps for one app, a link straight to the right page, and the one button that finishes the job. */
@Composable
fun SourceGuideScreen(vm: MainViewModel, id: String, go: (String) -> Unit, onBack: () -> Unit) {
    val s = SOURCES.firstOrNull { it.id == id } ?: SOURCES.first()
    val links = LocalUriHandler.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            vm.importFiles(uris, source = s.id)
            go(Routes.IMPORT)
        }
    }
    val act: () -> Unit = {
        when (s.action) {
            SourceAction.FILE -> picker.launch(IMPORT_MIME)
            SourceAction.FUND -> go(Routes.ADD_FUND)
            SourceAction.TYPED -> go(Routes.IMPORT_TYPED)
        }
    }
    SubScreen(s.name, onBack, actions = { MissionButton(Quest.IMPORT) }, bottomBar = { ActionBar(s.actionLabel, onClick = act) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(8.dp))
            AppCard { NumberedSteps(s.steps) }
            if (s.url != null) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = { runCatching { links.openUri(s.url) } }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(s.urlLabel ?: "Open the website")
                }
            }
            if (s.note != null) {
                Spacer(Modifier.height(12.dp))
                Muted(s.note)
            }
            if (s.action == SourceAction.FILE) {
                SectionTitle("Even quicker")
                AppCard {
                    Muted("When the download finishes, tap its notification or find it in your file manager, choose Share or Open with, and pick Portfolio Engine. The app opens straight on the review screen.")
                }
                Spacer(Modifier.height(12.dp))
                Muted("Files are read on this phone and turned into tax lots. Nothing is uploaded, and nothing is saved until you confirm.")
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

/** The same guides, folded, for screens that cannot navigate away (the import screen mid-flow). */
@Composable
fun FileGuides() {
    SOURCES.filter { it.action == SourceAction.FILE }.forEach { s ->
        Disclosure(s.name, subtitle = s.sub) {
            NumberedSteps(s.steps)
            if (s.note != null) {
                Spacer(Modifier.height(10.dp))
                Muted(s.note)
            }
        }
    }
}
