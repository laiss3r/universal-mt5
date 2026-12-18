package com.universalmt5.app.ui.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.universalmt5.app.data.model.UserOut
import com.universalmt5.app.ui.navigation.Routes
import com.universalmt5.app.ui.theme.UmtColors

/**
 * MT5-style navigation drawer: account header (name, login/server, demo ribbon) plus the familiar
 * MT5 menu (Trade, News, Mailbox, Journal, Settings, …). Items map onto real screens where the app
 * has them and open a short note where the MT5 service is out of scope for this build.
 */
@Composable
fun UmtDrawer(
    user: UserOut,
    isDemo: Boolean,
    onNavigate: (String) -> Unit,
    onNote: (String) -> Unit,
    onClose: () -> Unit,
) {
    ModalDrawerSheet(
        drawerContainerColor = UmtColors.Background,
        drawerShape = RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp),
    ) {
        Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState())) {
            AccountHeader(user, isDemo, onNavigate)
            Spacer(Modifier.height(8.dp))
            MenuItem(Icons.Filled.Link, "Connect to MT5") { onNavigate(Routes.CONNECT); onClose() }
            MenuItem(Icons.AutoMirrored.Filled.ShowChart, "Trade") { onNavigate(Routes.TRADE); onClose() }
            MenuItem(Icons.Filled.Newspaper, "News") { onNote("News feeds are not part of this build."); onClose() }
            MenuItem(Icons.Filled.AccountBalanceWallet, "Mailbox") { onNote("Mailbox is not part of this build."); onClose() }
            MenuItem(Icons.Filled.Info, "Journal") { onNavigate(Routes.HISTORY); onClose() }
            MenuItem(Icons.Filled.Settings, "Settings") { onNavigate(Routes.SETTINGS); onClose() }
            MenuItem(Icons.Filled.Info, "Economic calendar") { onNote("The economic calendar is not part of this build."); onClose() }
            MenuItem(Icons.Filled.AccountBalanceWallet, "Traders Community") { onNote("Traders Community is not part of this build."); onClose() }
            MenuItem(Icons.AutoMirrored.Filled.ShowChart, "Trading Bot") { onNavigate(Routes.BOT); onClose() }
            MenuItem(Icons.Filled.Info, "User guide") { onNavigate(Routes.SETTINGS); onClose() }
            MenuItem(Icons.Filled.Info, "About") { onNavigate(Routes.SETTINGS); onClose() }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AccountHeader(user: UserOut, isDemo: Boolean, onNavigate: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(UmtColors.Brand), contentAlignment = Alignment.Center) {
                Text(user.display_name.take(1).uppercase(), style = MaterialTheme.typography.titleLarge, color = Color.White)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(user.display_name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(user.email, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (isDemo) {
            Box(
                Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(topStart = 8.dp, bottomStart = 8.dp)).background(UmtColors.Profit).padding(horizontal = 12.dp, vertical = 3.dp),
            ) {
                Text("Demo", style = MaterialTheme.typography.labelMedium, color = Color.White, fontWeight = FontWeight.Bold)
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().clickable { onNavigate(Routes.CONNECT) }.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Edit, contentDescription = null, tint = UmtColors.Info, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text("Connect / manage accounts", style = MaterialTheme.typography.bodyMedium, color = UmtColors.Info)
    }
}

@Composable
private fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}
