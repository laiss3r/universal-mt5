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
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.data.remote.SessionEvent
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.navigation.MainNavHost
import com.universalmt5.app.ui.theme.UmtColors

/**
 * Local-first root. There is no sign-in screen and no cloud login: the app opens straight to the
 * MT5 terminal. With no connected account it runs on the built-in market simulator (demo);
 * connecting a real MT5 account is optional and available from the "Connect to MT5" screen.
 * Authentication to the backend happens quietly with the on-device pairing secret.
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
            else -> MainNavHost(container, user ?: demoUser())
        }
    }
}

private fun demoUser(): UserOut = UserOut(
    id = "demo",
    display_name = "Demo trader",
    email = "Demo — simulated feed",
    active_account_id = null,
)
