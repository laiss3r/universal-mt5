package com.universalmt5.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Message
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CandlestickChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.universalmt5.app.R
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.accounts.AccountDetailScreen
import com.universalmt5.app.ui.accounts.AccountFormScreen
import com.universalmt5.app.ui.accounts.AccountsScreen
import com.universalmt5.app.ui.ai.AiScreen
import com.universalmt5.app.ui.bot.BotScreen
import com.universalmt5.app.ui.chart.ChartScreen
import com.universalmt5.app.ui.connect.BrokerLoginScreen
import com.universalmt5.app.ui.connect.ConnectMt5Screen
import com.universalmt5.app.ui.connect.FindBrokerScreen
import com.universalmt5.app.ui.dashboard.DashboardScreen
import com.universalmt5.app.ui.menu.UmtDrawer
import com.universalmt5.app.ui.messages.MessagesScreen
import com.universalmt5.app.ui.quotes.QuotesScreen
import com.universalmt5.app.ui.risk.RiskScreen
import com.universalmt5.app.ui.settings.SettingsScreen
import com.universalmt5.app.ui.strategies.StrategyDetailScreen
import com.universalmt5.app.ui.strategies.StrategyFormScreen
import com.universalmt5.app.ui.strategies.StrategiesScreen
import com.universalmt5.app.ui.theme.UmtColors
import com.universalmt5.app.ui.trading.HistoryScreen
import com.universalmt5.app.ui.trading.TradingScreen
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: Int, val icon: ImageVector)

// MT5's signature bottom navigation: Quotes | Charts | Trade | History | Messages
private val tabs = listOf(
    Tab(Routes.QUOTES, R.string.nav_quotes, Icons.Filled.CandlestickChart),
    Tab(Routes.CHARTS, R.string.nav_charts, Icons.AutoMirrored.Filled.ShowChart),
    Tab(Routes.TRADE, R.string.nav_trade, Icons.Filled.AccountBalanceWallet),
    Tab(Routes.HISTORY, R.string.nav_history, Icons.Filled.History),
    Tab(Routes.MESSAGES, R.string.nav_messages, Icons.AutoMirrored.Filled.Message),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainNavHost(container: AppContainer, user: UserOut) {
    val nav = rememberNavController()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    var note by remember { mutableStateOf<String?>(null) }
    val isSimulated = container.demo.isSimulated

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            UmtDrawer(
                user = user,
                isDemo = isSimulated,
                onNavigate = { route -> nav.navigate(route) },
                onNote = { msg -> note = msg },
                onClose = { scope.launch { drawerState.close() } },
            )
        },
    ) {
        Scaffold(
            containerColor = UmtColors.Background,
            topBar = {
                UmtTopBar(title = titleFor(currentRoute), onMenu = { scope.launch { drawerState.open() } })
            },
            bottomBar = {
                NavigationBar(containerColor = UmtColors.Surface, tonalElevation = 0.dp) {
                    tabs.forEach { tab ->
                        val selected = currentRoute == tab.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                nav.navigate(tab.route) {
                                    popUpTo(nav.graph.startDestinationId) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            label = { Text(stringResource(tab.label)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = UmtColors.Info,
                                selectedTextColor = UmtColors.Info,
                                indicatorColor = UmtColors.SurfaceHighest,
                                unselectedIconColor = UmtColors.TextMuted,
                                unselectedTextColor = UmtColors.TextMuted,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            NavHost(navController = nav, startDestination = Routes.QUOTES, modifier = Modifier.padding(padding)) {
                composable(Routes.QUOTES) { QuotesScreen(container, nav) }
                composable(Routes.CHARTS) { ChartScreen(container, nav, symbol = "EURUSD") }
                composable(Routes.CHART, arguments = listOf(navArgument("symbol") { type = NavType.StringType })) { entry ->
                    ChartScreen(container, nav, entry.arguments?.getString("symbol").orEmpty())
                }
                composable(Routes.TRADE) { TradingScreen(container, user, nav) }
                composable(Routes.HISTORY) { HistoryScreen(container, nav) }
                composable(Routes.MESSAGES) { MessagesScreen() }

                // Drawer destinations
                composable(Routes.DASHBOARD) { DashboardScreen(container, user, nav) }
                composable(Routes.ACCOUNTS) { AccountsScreen(container, nav) }
                composable(Routes.ACCOUNT_DETAIL, arguments = listOf(navArgument("accountId") { type = NavType.StringType })) { entry ->
                    AccountDetailScreen(container, nav, entry.arguments?.getString("accountId").orEmpty())
                }
                composable(
                    Routes.ACCOUNT_FORM,
                    arguments = listOf(navArgument("editId") { type = NavType.StringType; nullable = true; defaultValue = null }),
                ) { entry -> AccountFormScreen(container, nav, editId = entry.arguments?.getString("editId")) }
                composable(Routes.RISK, arguments = listOf(navArgument("accountId") { type = NavType.StringType })) { entry ->
                    RiskScreen(container, nav, entry.arguments?.getString("accountId").orEmpty())
                }
                composable(Routes.STRATEGIES) { StrategiesScreen(container, nav) }
                composable(
                    Routes.STRATEGY_FORM,
                    arguments = listOf(
                        navArgument("strategyId") { type = NavType.StringType; nullable = true; defaultValue = null },
                        navArgument("accountId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) { entry ->
                    StrategyFormScreen(
                        container,
                        nav,
                        strategyId = entry.arguments?.getString("strategyId")?.takeIf { it.isNotBlank() },
                        accountId = entry.arguments?.getString("accountId")?.takeIf { it.isNotBlank() },
                    )
                }
                composable(Routes.STRATEGY_DETAIL, arguments = listOf(navArgument("strategyId") { type = NavType.StringType })) { entry ->
                    StrategyDetailScreen(container, nav, entry.arguments?.getString("strategyId").orEmpty())
                }
                composable(Routes.AI) { AiScreen(container, user, nav) }
                composable(Routes.BOT) { BotScreen(container, nav) }
                composable(Routes.SETTINGS) { SettingsScreen(container, user, nav) }
                composable(Routes.FIND_BROKER) { FindBrokerScreen(container, nav) }
                composable(Routes.CONNECT) { ConnectMt5Screen(container, nav) }
                composable(Routes.BROKER_LOGIN, arguments = listOf(navArgument("brokerId") { type = NavType.StringType })) { entry ->
                    BrokerLoginScreen(container, nav, entry.arguments?.getString("brokerId").orEmpty())
                }
            }
        }
    }

    note?.let { msg ->
        AlertDialog(
            onDismissRequest = { note = null },
            title = { Text("Not in this build") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { note = null }) { Text("OK") } },
            containerColor = UmtColors.SurfaceHigh,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UmtTopBar(title: String, onMenu: () -> Unit) {
    TopAppBar(
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        navigationIcon = {
            IconButton(onClick = onMenu) { Icon(Icons.Filled.Menu, contentDescription = "Menu") }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = UmtColors.Background,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
        ),
    )
}

private fun titleFor(route: String?): String = when (route) {
    Routes.QUOTES -> "Quotes"
    Routes.CHARTS, Routes.CHART -> "Charts"
    Routes.TRADE -> "Trade"
    Routes.HISTORY -> "History"
    Routes.MESSAGES -> "Messages"
    Routes.DASHBOARD -> "Dashboard"
    Routes.ACCOUNTS, Routes.ACCOUNT_DETAIL, Routes.ACCOUNT_FORM -> "Accounts"
    Routes.STRATEGIES, Routes.STRATEGY_FORM, Routes.STRATEGY_DETAIL -> "Algo Trading"
    Routes.AI -> "AI Assistant"
    Routes.RISK -> "Risk"
    Routes.SETTINGS -> "Settings"
    Routes.CONNECT, Routes.FIND_BROKER, Routes.BROKER_LOGIN -> "Connect to MT5"
    else -> "Universal MT5"
}
