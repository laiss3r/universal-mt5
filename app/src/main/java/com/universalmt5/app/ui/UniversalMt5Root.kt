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
import com.universalmt5.app.ui.navigation.RootNavHost
import com.universalmt5.app.ui.theme.UmtColors

/**
 * Decides between the authentication flow and the signed-in shell, keeps the live socket in sync
 * with the session, and reacts to session-loss events emitted by the session manager.
 */
@Composable
fun UniversalMt5Root(container: AppContainer, user: UserOut?) {
    val session = container.session
    var restoring by remember { mutableStateOf(true) }
    var bootError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        // Attempt to restore a previous session; a missing refresh token means a clean sign-out.
        val restored = runCatching { session.restore() }.getOrDefault(false)
        restoring = false
    }

    LaunchedEffect(user?.id) {
        if (user != null) {
            bootError = null
            container.live.start()
        } else {
            container.live.stop()
        }
    }

    LaunchedEffect(Unit) {
        session.events.collect { event ->
            when (event) {
                is SessionEvent.SessionLost -> {
                    container.live.stop()
                    runCatching { container.clearUserData() }
                }
                is SessionEvent.LoggedOut -> {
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
            user == null -> RootNavHost(container)
            else -> MainNavHost(container, user)
        }
    }
}
