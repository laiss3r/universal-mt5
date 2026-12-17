package com.universalmt5.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.rememberNavController
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.data.remote.SessionEvent
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.accounts.AccountFormScreen
import com.universalmt5.app.ui.connect.BrokerLoginScreen
import com.universalmt5.app.ui.connect.FindBrokerScreen
import com.universalmt5.app.ui.navigation.MainNavHost
import com.universalmt5.app.ui.theme.UmtColors

/**
 * Local-first root. There is no sign-in screen and no cloud login: the app opens straight to the
 * dashboard when a trading account is stored on-device, or to an MT5-style "connect account" form on
 * first run. Authentication to the backend happens quietly with the on-device pairing secret.
 */
@Composable
fun UniversalMt5Root(container: AppContainer, user: UserOut?) {
    val session = container.session
    val activeAccount by session.activeAccount.collectAsStateWithLifecycle()
    var restoring by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        runCatching { session.restore() }
        restoring = false
    }

    LaunchedEffect(activeAccount?.accountId) {
        if (activeAccount != null) container.live.start() else container.live.stop()
    }

    LaunchedEffect(Unit) {
        session.events.collect { event ->
            when (event) {
                is SessionEvent.SessionLost, is SessionEvent.SignedOut -> {
                    container.live.stop()
                    runCatching { container.clearUserData() }
                }
                else -> Unit
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = UmtColors.Background) {
        when {
            restoring -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = UmtColors.Brand, strokeWidth = 2.5.dp)
            }
            // Terminal UI mode: always show the terminal. With no connected account it runs on the
            // built-in market simulator (demo) — login/connect is optional and reachable from Accounts.
            else -> MainNavHost(container, user ?: demoUser())
        }
    }
}

private fun com.universalmt5.app.data.local.LocalAccount.toUserShim(): UserOut = UserOut(
    id = accountId,
    display_name = name,
    email = "MT5 $accountLogin @ $server",
    active_account_id = accountId,
)

/**
 * First-run: the MT5-style connect flow — find a broker in the registry, then log in on the broker
 * login screen (or enter a broker manually). Credentials are stored on-device; no cloud account.
 */
@Composable
private fun FirstRunConnect(container: AppContainer) {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = com.universalmt5.app.ui.navigation.Routes.FIND_BROKER) {
        composable(com.universalmt5.app.ui.navigation.Routes.FIND_BROKER) { FindBrokerScreen(container, nav) }
        composable(
            com.universalmt5.app.ui.navigation.Routes.BROKER_LOGIN,
            arguments = listOf(navArgument("brokerId") { type = NavType.StringType }),
        ) { entry -> BrokerLoginScreen(container, nav, entry.arguments?.getString("brokerId").orEmpty()) }
        composable(
            com.universalmt5.app.ui.navigation.Routes.ACCOUNT_FORM,
            arguments = listOf(navArgument("editId") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { AccountFormScreen(container, nav, editId = it.arguments?.getString("editId")) }
    }
}

private fun demoUser(): UserOut = UserOut(
    id = "demo",
    display_name = "Demo trader",
    email = "Demo — simulated feed",
    active_account_id = null,
)
