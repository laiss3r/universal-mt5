package com.universalmt5.app.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import com.universalmt5.app.domain.Broker
import com.universalmt5.app.domain.BrokerRegistry
import com.universalmt5.app.di.AppContainer
import com.universalmt5.app.ui.common.BaseViewModel
import com.universalmt5.app.ui.common.containerFactory
import com.universalmt5.app.ui.components.InfoRow
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors
import kotlinx.coroutines.delay

class FindBrokerViewModel : BaseViewModel() {
    val query = mutableStateOf("")
    val results = mutableStateOf(BrokerRegistry.brokers)
    val searching = mutableStateOf(false)
    var selected by mutableStateOf<Broker?>(null)

    fun search(q: String) {
        query.value = q
        searching.value = true
    }

    fun finishSearch() {
        results.value = BrokerRegistry.search(query.value)
        searching.value = false
    }
}

/**
 * MT5-style broker directory: search real brokerage companies, see their legal names and official
 * servers, then continue to a broker login screen. "Can't find your broker" falls back to manual
 * entry.
 */
@Composable
fun FindBrokerScreen(container: AppContainer, nav: NavController) {
    val vm: FindBrokerViewModel = viewModel(factory = containerFactory(container) { FindBrokerViewModel() })
    val query by vm.query
    val results by vm.results
    val searching by vm.searching
    var infoBroker by remember { mutableStateOf<Broker?>(null) }

    // Simulate the live-directory lookup feel (brief spinner) while filtering.
    LaunchedEffect(query) {
        vm.searching.value = true
        delay(280)
        vm.finishSearch()
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
            IconButton(onClick = { nav.popBackStack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
            Text("Brokers", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { vm.search(it) },
            placeholder = { Text("Find broker", color = UmtColors.TextMuted) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null, tint = UmtColors.TextSecondary) },
            trailingIcon = {
                if (query.isNotEmpty()) IconButton(onClick = { vm.search("") }) { Icon(Icons.Filled.Close, contentDescription = "Clear") }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                focusedContainerColor = UmtColors.SurfaceHigh,
                unfocusedContainerColor = UmtColors.SurfaceHigh,
                cursorColor = UmtColors.Brand,
            ),
        )

        Spacer(Modifier.height(8.dp))

        Box(Modifier.weight(1f)) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                items(results) { broker -> BrokerRow(broker, onClick = { nav.navigate(Routes.brokerLogin(broker.id)) }, onInfo = { infoBroker = broker }) }
                item { Spacer(Modifier.height(120.dp)) }
            }

            if (searching) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.Center).size(40.dp),
                    color = UmtColors.Brand,
                    strokeWidth = 3.dp,
                )
            }
        }

        // Regulated-broker disclaimer (as in MT5)
        Text(
            "The application may feature brokerage companies which may not be regulated in your country. "
                + "Exercise caution and responsibility before opening an account with any brokerage company.",
            style = MaterialTheme.typography.bodySmall,
            color = UmtColors.TextMuted,
            modifier = Modifier.padding(vertical = 8.dp),
        )

        // Can't find your broker -> manual entry
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(UmtColors.SurfaceHighest)
                .clickable { nav.navigate(Routes.brokerLogin("manual")) }.padding(vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("CAN'T FIND YOUR BROKER?", style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
    }

    infoBroker?.let { broker ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { infoBroker = null },
            title = { Text(broker.legalName) },
            text = {
                Column {
                    InfoRow("Brand", broker.brand)
                    InfoRow("Live servers", broker.liveServers().joinToString { it.name }.ifEmpty { "—" })
                    InfoRow("Demo servers", broker.demoServers().joinToString { it.name }.ifEmpty { "—" })
                }
            },
            confirmButton = { TextButton(onClick = { infoBroker = null }) { Text("Close") } },
            containerColor = UmtColors.SurfaceHigh,
        )
    }
}

@Composable
private fun BrokerRow(broker: Broker, onClick: () -> Unit, onInfo: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(Color(broker.accent)),
            contentAlignment = Alignment.Center,
        ) {
            Text(broker.initial, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(broker.legalName, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(broker.brand, style = MaterialTheme.typography.bodyMedium, color = UmtColors.Info, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onInfo) { Icon(Icons.Filled.Info, contentDescription = "Info", tint = UmtColors.TextMuted) }
    }
    HorizontalDivider()
}

@Composable
private fun HorizontalDivider() {
    androidx.compose.material3.HorizontalDivider(color = UmtColors.Border, thickness = 0.6.dp)
}
