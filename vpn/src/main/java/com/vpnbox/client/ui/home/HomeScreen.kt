package com.vpnbox.client.ui.home

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.item
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.vpnbox.client.core.NetworkTester
import com.vpnbox.client.data.ServerProfile
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.data.SettingsRepository
import com.vpnbox.client.ui.Routes
import com.vpnbox.client.ui.components.*
import com.vpnbox.client.ui.theme.VpnBoxPalette
import com.vpnbox.client.vpn.BoxVpnService
import com.vpnbox.client.vpn.VpnState
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(nav: NavHostController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { ServerRepository(context) }
    val settingsRepo = remember { SettingsRepository(context) }
    val servers by repo.servers.collectAsState(initial = emptyList())
    val settings by settingsRepo.settings.collectAsState(initial = SettingsRepository.Settings())
    val vpn by VpnState.state.collectAsState()
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var pendingConnect by remember { mutableStateOf<String?>(null) }

    fun doConnect(id: String?) {
        scope.launch {
            id?.let { settingsRepo.setSelectedServer(it) }
            BoxVpnService.connect(context, id)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) pendingConnect?.let { doConnect(it) }
    }

    fun requestConnect(id: String?) {
        val prep = runCatching { BoxVpnService.prepare(context) }.getOrNull()
        if (prep != null) { pendingConnect = id; permLauncher.launch(prep) }
        else doConnect(id)
    }

    val filtered = if (search.isBlank()) servers else servers.filter {
        it.displayName.contains(search, true) || it.address.contains(search, true) || it.protocol.contains(search, true)
    }

    ScreenScaffold(
        title = "VpnBox",
        nav = nav,
        fab = {
            FloatingActionButton(
                onClick = { nav.navigate(Routes.IMPORT) },
                containerColor = VpnBoxPalette.Neon, contentColor = VpnBoxPalette.Black
            ) { Icon(Icons.Filled.Add, "Add") }
        }
    ) {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Spacer(Modifier.height(4.dp)) }
            item { StatusPanel(vpn, settings.tunEnabled, onToggle = {
                if (vpn.status == VpnState.Status.CONNECTED) BoxVpnService.disconnect(context)
                else requestConnect(settings.selectedServerId)
            }) }
            item {
                OutlinedTextField(
                    value = search, onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search servers…", color = VpnBoxPalette.TextDisabled) },
                    leadingIcon = { Icon(Icons.Filled.Search, null, tint = VpnBoxPalette.TextSecondary) },
                    singleLine = true, shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke,
                        cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary,
                        unfocusedTextColor = VpnBoxPalette.TextPrimary
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search)
                )
            }
            item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Servers (${filtered.size})", color = VpnBoxPalette.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    scope.launch { val r = NetworkTester.pingAll(servers); r.forEach { (id, p) -> repo.updatePing(id, p) } }
                }) {
                    Icon(Icons.Filled.Speed, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp)); Text("Ping all", color = VpnBoxPalette.Neon, fontSize = 12.sp)
                }
            } }
            items(filtered, key = { it.id }) { s ->
                ServerCard(
                    server = s,
                    selectedId = if (vpn.status == VpnState.Status.CONNECTED) settings.selectedServerId else null,
                    onConnect = { requestConnect(s.id) },
                    onEdit = { nav.navigate("${Routes.EDITOR}?serverId=${s.id}") },
                    onShare = { nav.navigate("${Routes.QR}?serverId=${s.id}") },
                    onDelete = { scope.launch { repo.deleteServer(s.id) } },
                    onToggleFavorite = { scope.launch { repo.setFavorite(s.id, !s.isFavorite) } },
                )
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
    }
}

@Composable
fun StatusPanel(
    state: VpnState.UiState,
    tunEnabled: Boolean,
    onToggle: () -> Unit,
) {
    val connected = state.status == VpnState.Status.CONNECTED
    val connecting = state.status == VpnState.Status.CONNECTING || state.status == VpnState.Status.DISCONNECTING
    val color = when {
        connected -> VpnBoxPalette.Success
        connecting -> VpnBoxPalette.Warning
        state.status == VpnState.Status.ERROR -> VpnBoxPalette.Danger
        else -> VpnBoxPalette.Neon
    }
    GlassCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // animated pulse ring
            val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(1f, 1.18f, infiniteRepeatable(tween(900), RepeatMode.Reverse))
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(18.dp)).background(color.copy(alpha = 0.15f * if (connected) pulse else 1f)),
                contentAlignment = Alignment.Center) {
                Icon(if (connected) Icons.Filled.Lock else Icons.Filled.LockOpen, null, tint = color, modifier = Modifier.size(28.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(when (state.status) {
                    VpnState.Status.CONNECTED -> "Connected"
                    VpnState.Status.CONNECTING -> "Connecting…"
                    VpnState.Status.DISCONNECTING -> "Disconnecting…"
                    VpnState.Status.ERROR -> "Error"
                    else -> "Disconnected"
                }, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(state.serverName.ifBlank { if (tunEnabled) "TUN / VPN mode" else "Proxy-only mode" },
                    color = VpnBoxPalette.TextSecondary, fontSize = 12.sp, maxLines = 1)
                if (state.publicIp.isNotBlank()) {
                    Text("IP: ${state.publicIp}", color = VpnBoxPalette.TextSecondary, fontSize = 11.sp)
                }
            }
            NeonButton(
                text = if (connected) "Stop" else "Connect",
                onClick = onToggle, danger = connected,
                icon = if (connected) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                modifier = Modifier.width(116.dp)
            )
        }
        if (connected) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TrafficStat("↓ Down", humanBytes(state.downBytes), humanBytes(state.downSpeed) + "/s", VpnBoxPalette.Neon)
                TrafficStat("↑ Up", humanBytes(state.upBytes), humanBytes(state.upSpeed) + "/s", VpnBoxPalette.Success)
            }
        }
        if (state.status == VpnState.Status.ERROR && state.error.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(state.error, color = VpnBoxPalette.Danger, fontSize = 12.sp)
        }
    }
}

@Composable
fun TrafficStat(label: String, total: String, speed: String, color: Color) {
    Column {
        Text(label, color = VpnBoxPalette.TextSecondary, fontSize = 11.sp)
        Text(total, color = color, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text(speed, color = VpnBoxPalette.TextDisabled, fontSize = 11.sp)
    }
}
