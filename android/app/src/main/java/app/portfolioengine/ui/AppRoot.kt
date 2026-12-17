package app.portfolioengine.ui

import app.portfolioengine.ui.components.FlightHost
import androidx.compose.material.icons.filled.*
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.portfolioengine.MainViewModel
import app.portfolioengine.ui.components.AppButton
import app.portfolioengine.ui.components.FeatureMuted
import app.portfolioengine.ui.components.Horizon
import app.portfolioengine.ui.components.Muted
import app.portfolioengine.ui.screens.AddHoldingScreen
import app.portfolioengine.ui.screens.BacktestScreen
import app.portfolioengine.ui.screens.DepositsScreen
import app.portfolioengine.ui.screens.ImportScreen
import app.portfolioengine.ui.screens.LabTab
import app.portfolioengine.ui.screens.MoreTab
import app.portfolioengine.ui.screens.OnboardingScreen
import app.portfolioengine.ui.screens.OtherAssetsScreen
import app.portfolioengine.ui.screens.PlanTab
import app.portfolioengine.ui.screens.PortfolioTab
import app.portfolioengine.ui.screens.ProfileScreen
import app.portfolioengine.ui.screens.SettingsScreen
import app.portfolioengine.ui.screens.SourceGuideScreen
import app.portfolioengine.ui.screens.SourcesScreen
import app.portfolioengine.ui.screens.StarterScreen
import app.portfolioengine.ui.screens.StrategyReplayScreen
import app.portfolioengine.ui.screens.StockReviewScreen
import app.portfolioengine.ui.screens.TodayTab
import app.portfolioengine.ui.screens.WebScreen

object Routes {
    const val HOME = "home"
    const val IMPORT = "import"
    const val IMPORT_TYPED = "import?typed=true"
    const val STARTER = "starter"
    const val ADD = "add"
    const val ADD_FUND = "add?fund=true"
    const val PROFILE = "profile"
    const val DEPOSITS = "deposits"
    const val OTHERS = "others"
    const val BACKTEST = "backtest"
    const val STOCK = "stock-review"
    const val STOCK_REPLAY = "stock-replay"
    const val CREW = "stock-profile"
    const val STRATEGY_REPLAY = "strategy-replay"
    const val SETTINGS = "settings"
    const val SOURCES = "sources"
    fun guide(id: String) = "guide/$id"
    fun web(path: String, title: String, scripts: Boolean, fragment: String = "") =
        "web?path=${Uri.encode(path)}&title=${Uri.encode(title)}&scripts=$scripts&fragment=${Uri.encode(fragment)}"
}

@Composable
fun AppRoot(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val incoming by vm.incoming.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // a shared file opens the import screen as soon as the engine is up
    LaunchedEffect(incoming, state.booting) {
        if (incoming.isNotEmpty() && !state.booting && state.bootError == null) {
            vm.importFiles(incoming)
            vm.incoming.value = emptyList()
            nav.navigate(Routes.IMPORT) { launchSingleTop = true }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
      Box(Modifier.fillMaxSize()) {
        when {
            state.booting -> Booting(vm.engineActivity.collectAsStateWithLifecycle().value)
            state.bootError != null -> BootFailed(state.bootError!!, vm::boot)
            else -> FlightHost { AppNav(vm, nav) }
        }
        // screens draw their own bars; messages float above whatever is showing
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
      }
    }
}

@Composable
private fun Booting(activity: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.padding(24.dp)) {
            Horizon {
                Text("Portfolio Engine", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(8.dp))
                Text(activity, color = FeatureMuted, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(18.dp))
                LinearProgressIndicator(Modifier.width(128.dp), color = FeatureMuted, trackColor = FeatureMuted.copy(alpha = .2f))
            }
        }
    }
}

@Composable
private fun BootFailed(message: String, retry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("The engine did not start", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Muted(message)
        Spacer(Modifier.height(20.dp))
        AppButton(onClick = retry) { Text("Try again") }
    }
}

@Composable
private fun AppNav(vm: MainViewModel, nav: NavHostController) {
    val back: () -> Unit = { nav.popBackStack() }
    NavHost(navController = nav, startDestination = Routes.HOME) {
        composable(Routes.HOME) { Home(vm, nav) }
        composable("import?typed={typed}", arguments = listOf(navArgument("typed") { type = NavType.BoolType; defaultValue = false })) {
            ImportScreen(vm, typed = it.arguments?.getBoolean("typed") ?: false, onBack = back)
        }
        composable(Routes.STARTER) { StarterScreen(vm, onBack = back) }
        composable(Routes.SOURCES) { SourcesScreen(go = { r -> nav.navigate(r) }, onBack = back) }
        composable("guide/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
            SourceGuideScreen(vm, id = it.arguments?.getString("id").orEmpty(), go = { r ->
                // once a file is picked the guide has done its job, so Back from the import goes home
                nav.navigate(r) { if (r == Routes.IMPORT) popUpTo("guide/{id}") { inclusive = true } }
            }, onBack = back)
        }
        composable("add?fund={fund}", arguments = listOf(navArgument("fund") { type = NavType.BoolType; defaultValue = false })) {
            AddHoldingScreen(vm, fund = it.arguments?.getBoolean("fund") ?: false, onBack = back)
        }
        composable(Routes.PROFILE) { ProfileScreen(vm, onBack = back) }
        composable(Routes.CREW) { ProfileScreen(vm, onBack = back, openStock = true) }
        composable(Routes.STOCK) { StockReviewScreen(vm, false, back) { nav.navigate(Routes.CREW) } }
        composable(Routes.STOCK_REPLAY) { StockReviewScreen(vm, true, back) { nav.navigate(Routes.CREW) } }
        composable(Routes.DEPOSITS) { DepositsScreen(vm, onBack = back) }
        composable(Routes.OTHERS) { OtherAssetsScreen(vm, onBack = back) }
        val replay = { nav.navigate(Routes.STRATEGY_REPLAY) { launchSingleTop = true } }
        composable(Routes.BACKTEST) { BacktestScreen(vm, onBack = back) }
        composable(Routes.SETTINGS) { SettingsScreen(vm, onBack = back, replay = replay) }
        composable(Routes.STRATEGY_REPLAY) {
            StrategyReplayScreen(vm, onBack = back) { path, fragment ->
                nav.navigate(Routes.web(path, "Flight recorder", true, fragment))
            }
        }
        composable(
            "web?path={path}&title={title}&scripts={scripts}&fragment={fragment}",
            arguments = listOf(
                navArgument("path") { type = NavType.StringType },
                navArgument("title") { type = NavType.StringType; defaultValue = "Report" },
                navArgument("scripts") { type = NavType.BoolType; defaultValue = false },
                navArgument("fragment") { type = NavType.StringType; defaultValue = "" },
            ),
        ) {
            WebScreen(
                path = it.arguments?.getString("path").orEmpty(),
                title = it.arguments?.getString("title").orEmpty(),
                scripts = it.arguments?.getBoolean("scripts") ?: false,
                onBack = back,
                fragment = it.arguments?.getString("fragment").orEmpty(),
            )
        }
    }
}

private data class Tab(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun Home(vm: MainViewModel, nav: NavHostController) {
    val state by vm.state.collectAsStateWithLifecycle()
    val go: (String) -> Unit = { nav.navigate(it) { launchSingleTop = true } }
    if (!state.hasHoldings) {
        OnboardingScreen(vm, go)
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = tab != 0) { tab = 0 }
    val tabState = rememberSaveableStateHolder()
    val tabs = remember {
        listOf(
            Tab("Today", Icons.Filled.WbSunny), Tab("Plan", Icons.Filled.Navigation),
            Tab("Assets", Icons.Filled.Inventory2), Tab("Lab", Icons.Filled.History),
            Tab("More", Icons.Filled.AccountCircle),
        )
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        bottomBar = {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                    tabs.forEachIndexed { i, t ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(t.icon, contentDescription = null) },
                            label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primary,
                                selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                            ),
                        )
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            tabState.SaveableStateProvider(tab) {
                when (tab) {
                    0 -> TodayTab(vm, state, openPlan = { tab = 1 }, openPortfolio = { tab = 2 }, go = go)
                    1 -> PlanTab(vm, state, openPortfolio = { tab = 2 }, openLab = { tab = 3 }, openStocks = { go(Routes.STOCK) })
                    2 -> PortfolioTab(vm, state, go)
                    3 -> LabTab(vm, go)
                    else -> MoreTab(vm, state, go, openLab = { tab = 3 })
                }
            }
        }
    }
}
