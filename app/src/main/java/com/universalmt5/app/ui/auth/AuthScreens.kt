package com.universalmt5.app.ui.auth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.UiMessage
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.ErrorBanner
import com.universalmt5.app.ui.components.PrimaryButton
import com.universalmt5.app.ui.components.Tone
import com.universalmt5.app.ui.components.UmtTextField
import com.universalmt5.app.ui.theme.UmtColors

class AuthViewModel(private val container: AppContainer) : BaseViewModel() {
    val busy = androidx.compose.runtime.mutableStateOf(false)

    fun login(email: String, password: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            container.session.login(email, password).fold(
                onSuccess = { busy.value = false },
                onFailure = { e ->
                    busy.value = false
                    emitMessage(e.message ?: "Sign in failed")
                },
            )
        }
    }

    fun register(name: String, email: String, password: String) {
        busy.value = true
        safeRun(onSuccess = { busy.value = false }) {
            container.session.register(email, password, name).fold(
                onSuccess = { busy.value = false },
                onFailure = { e ->
                    busy.value = false
                    emitMessage(e.message ?: "Registration failed")
                },
            )
        }
    }
}

@Composable
fun LoginScreen(container: AppContainer, onRegister: () -> Unit) {
    val vm: AuthViewModel = viewModel(factory = containerFactory(container) { AuthViewModel(it) })
    AuthScaffold(
        title = "Welcome back",
        subtitle = "Sign in to your Universal MT5 workspace",
        primaryLabel = "Sign in",
        secondaryLabel = "New here? Create an account",
        onSecondary = onRegister,
        message = vm.message.collectAsState().value,
        busy = vm.busy.value,
        onSubmit = { _, email, password, _ -> vm.login(email, password) },
    )
}

@Composable
fun RegisterScreen(container: AppContainer, onBack: () -> Unit, onLoggedIn: () -> Unit) {
    val vm: AuthViewModel = viewModel(factory = containerFactory(container) { AuthViewModel(it) })
    AuthScaffold(
        title = "Create your workspace",
        subtitle = "Connect your MT5 broker accounts securely",
        primaryLabel = "Create account",
        secondaryLabel = "Already have an account? Sign in",
        onSecondary = onBack,
        message = vm.message.collectAsState().value,
        busy = vm.busy.value,
        showName = true,
        onSubmit = { name, email, password, _ -> vm.register(name, email, password) },
    )
}

@Composable
private fun AuthScaffold(
    title: String,
    subtitle: String,
    primaryLabel: String,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    message: UiMessage?,
    busy: Boolean,
    showName: Boolean = false,
    onSubmit: (name: String, email: String, password: String, server: String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp))) {
            Icon(Icons.Filled.ShowChart, contentDescription = null, tint = UmtColors.Brand, modifier = Modifier.size(36.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))

        if (message != null) {
            ErrorBanner(message.text, tone = if (message.isError) Tone.Negative else Tone.Positive)
            Spacer(Modifier.height(16.dp))
        }

        if (showName) {
            UmtTextField(name, { name = it }, "Display name")
            Spacer(Modifier.height(12.dp))
        }
        UmtTextField(email, { email = it }, "Email address")
        Spacer(Modifier.height(12.dp))
        UmtTextField(
            password,
            { password = it },
            "Password",
            visualTransformation = PasswordVisualTransformation(),
            supportingText = "At least 8 characters with a letter and a digit",
        )
        Spacer(Modifier.height(28.dp))

        PrimaryButton(
            text = primaryLabel,
            onClick = { onSubmit(name, email, password, "") },
            enabled = email.isNotBlank() && password.isNotBlank() && (!showName || name.isNotBlank()),
            loading = busy,
        )
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = onSecondary) { Text(secondaryLabel, color = UmtColors.BrandSoft, fontWeight = FontWeight.Medium) }
    }
}
