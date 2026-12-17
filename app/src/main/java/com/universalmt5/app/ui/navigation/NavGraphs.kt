package com.universalmt5.app.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.universalmt5.app.ui.chart.ChartScreen
import com.universalmt5.app.ui.connect.BrokerLoginScreen
import com.universalmt5.app.ui.connect.FindBrokerScreen
import com.universalmt5.app.ui.dashboard.DashboardScreen
import com.universalmt5.app.ui.risk.RiskScreen
import com.universalmt5.app.ui.quotes.QuotesScreen
import com.universalmt5.app.ui.settings.SettingsScreen
import com.universalmt5.app.ui.strategies.StrategyDetailScreen
import com.universalmt5.app.ui.strategies.StrategyFormScreen
import com.universalmt5.app.ui.strategies.StrategiesScreen
import com.universalmt5.app.ui.theme.UmtColors
import com.universalmt5.app.ui.trading.HistoryScreen
import com.universalmt5.app.ui.trading.TradingScreen

private data class Tab(val route: String, val label: Int, val icon: ImageVector, val activeIcon: ImageVector)

private val tabs = listOf(
    Tab(Routes.DASHBOARD, R.string.nav_dashboard, Icons.Outlined.Dashboard, Icons.Filled.Dashboard),
    Tab(Routes.ACCOUNTS, R.string.nav_accounts, Icons.Outlined.AccountBalanceWallet, Icons.Filled.AccountBalanceWallet),
    Tab(Routes.TRADING, R.string.nav_trading, Icons.Outlined.SwapHoriz, Icons.Filled.SwapHoriz),
    Tab(Routes.STRATEGIES, R.string.nav_strategies, Icons.Outlined.Insights, Icons.Filled.Insights),
    Tab(Routes.AI, R.string.nav_ai, Icons.Outlined.AutoAwesome, Icons.Filled.AutoAwesome),
)

@Composable
fun MainNavHost(container: AppContainer, user: UserOut) {
    val nav = rememberNavController()
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route
    val showBar = currentRoute in tabs.map { it.route }

    Scaffold(
        containerColor = UmtColors.Background,
        bottomBar = {
            if (showBar) {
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
                            icon = { Icon(if (selected) tab.activeIcon else tab.icon, contentDescription = null) },
                            label = { Text(stringResource(tab.label)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = UmtColors.BrandSoft,
                                selectedTextColor = UmtColors.BrandSoft,
                                indicatorColor = UmtColors.BrandContainer,
                                unselectedIconColor = UmtColors.TextMuted,
                                unselectedTextColor = UmtColors.TextMuted,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(navController = nav, startDestination = Routes.DASHBOARD, modifier = Modifier.padding(padding)) {
            composable(Routes.DASHBOARD) { DashboardScreen(container, user, nav) }
            composable(Routes.ACCOUNTS) { AccountsScreen(container, nav) }
            composable(Routes.ACCOUNT_DETAIL, arguments = listOf(navArgument("accountId") { type = NavType.StringType })) { entry ->
                AccountDetailScreen(container, nav, entry.arguments?.getString("accountId").orEmpty())
            }
            composable(
                Routes.ACCOUNT_FORM,
                arguments = listOf(navArgument("editId") { type = NavType.StringType; nullable = true; defaultValue = null }),
            ) { entry ->
                AccountFormScreen(container, nav, editId = entry.arguments?.getString("editId"))
            }
            composable(Routes.RISK, arguments = listOf(navArgument("accountId") { type = NavType.StringType })) { entry ->
                RiskScreen(container, nav, entry.arguments?.getString("accountId").orEmpty())
            }
            composable(Routes.TRADING) { TradingScreen(container, user, nav) }
            composable(Routes.HISTORY) { HistoryScreen(container, nav) }
            composable(Routes.STRATEGIES) { StrategiesScreen(container, nav) }
            composable(
                Routes.STRATEGY_FORM,
                arguments = listOf(
                    navArgument("strategyId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("accountId") { type = NavType.StringType; nullable = true; defaultValue = null },
                ),
            ) { entry ->
                StrategyFormScreen(container, nav, strategyId = entry.arguments?.getString("strategyId")?.takeIf { it.isNotBlank() }, accountId = entry.arguments?.getString("accountId")?.takeIf { it.isNotBlank() })
            }
            composable(Routes.STRATEGY_DETAIL, arguments = listOf(navArgument("strategyId") { type = NavType.StringType })) { entry ->
                StrategyDetailScreen(container, nav, entry.arguments?.getString("strategyId").orEmpty())
            }
            composable(Routes.AI) { AiScreen(container, user, nav) }
            composable(Routes.QUOTES) { QuotesScreen(container, nav) }
            composable(Routes.FIND_BROKER) { FindBrokerScreen(container, nav) }
            composable(Routes.BROKER_LOGIN, arguments = listOf(navArgument("brokerId") { type = NavType.StringType })) { entry ->
                BrokerLoginScreen(container, nav, entry.arguments?.getString("brokerId").orEmpty())
            }
            composable(Routes.CHART, arguments = listOf(navArgument("symbol") { type = NavType.StringType })) { entry ->
                ChartScreen(container, nav, entry.arguments?.getString("symbol").orEmpty())
            }
            composable(Routes.SETTINGS) { SettingsScreen(container, user, nav) }
        }
    }
}
