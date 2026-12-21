package com.vpnbox.client.ui.editor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.vpnbox.client.data.ServerProfile
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.ui.components.*
import com.vpnbox.client.ui.theme.VpnBoxPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
fun EditorScreen(nav: NavHostController, serverId: String?) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { ServerRepository(context) }
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf("vless") }
    var address by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("443") }
    var uuid by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var network by remember { mutableStateOf("tcp") }
    var security by remember { mutableStateOf("tls") }
    var sni by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var alpn by remember { mutableStateOf("") }
    var fingerprint by remember { mutableStateOf("chrome") }
    var flow by remember { mutableStateOf("") }
    var publicKey by remember { mutableStateOf("") }
    var shortId by remember { mutableStateOf("") }
    var spiderX by remember { mutableStateOf("") }
    var extra by remember { mutableStateOf("") }
    var allowInsecure by remember { mutableStateOf(false) }
    var mux by remember { mutableStateOf(true) }

    // Load existing
    LaunchedEffect(serverId) {
        if (serverId != null) {
            withContext(Dispatchers.IO) { repo.serverById(serverId) }?.let { p ->
                name = p.name; protocol = p.protocol; address = p.address; port = p.port.toString()
                uuid = p.uuid; password = p.password; username = p.username; network = p.network
                security = p.security; sni = p.sni; host = p.host; path = p.path; alpn = p.alpn
                fingerprint = p.fingerprint.ifBlank { "chrome" }; flow = p.flow; publicKey = p.publicKey
                shortId = p.shortId; spiderX = p.spiderX; extra = p.extra; allowInsecure = p.allowInsecure; mux = p.muxEnabled
            }
        }
    }

    ScreenScaffold(title = if (serverId != null) "Edit server" else "Add server", nav = nav, showBack = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp).verticalScroll(rememberScrollState())) {
            GlassCard(Modifier.fillMaxWidth()) {
                DropdownField("Protocol", protocol, listOf("vless", "vmess", "trojan", "shadowsocks", "socks", "http", "hysteria2", "tuic", "wireguard", "anytls")) { protocol = it }
                Spacer(Modifier.height(8.dp))
                Field("Name", name, { name = it })
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    Field("Address", address, { address = it }, Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Field("Port", port, { port = it }, Modifier.width(96.dp))
                }
                Spacer(Modifier.height(8.dp))
                if (protocol in listOf("vless", "vmess", "tuic")) { Field("UUID", uuid, { uuid = it }); Spacer(Modifier.height(8.dp)) }
                if (protocol in listOf("trojan", "anytls", "hysteria2", "tuic", "shadowsocks")) { Field("Password", password, { password = it }); Spacer(Modifier.height(8.dp)) }
                if (protocol in listOf("socks", "http")) {
                    Field("Username", username, { username = it }); Spacer(Modifier.height(8.dp))
                    Field("Password", password, { password = it }); Spacer(Modifier.height(8.dp))
                }
                if (protocol == "wireguard") { Field("Private key", extra, { extra = it }); Spacer(Modifier.height(8.dp)); Field("Public key (peer)", publicKey, { publicKey = it }); Spacer(Modifier.height(8.dp)); Field("Allowed IPs", path, { path = it }) }
                if (protocol == "shadowsocks") { Field("Method (aes-256-gcm…)", extra, { extra = it }); Spacer(Modifier.height(8.dp)) }
            }
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Transport / TLS", color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                DropdownField("Network", network, listOf("tcp", "ws", "grpc", "httpupgrade", "http", "quic")) { network = it }
                Spacer(Modifier.height(8.dp))
                DropdownField("Security", security, listOf("none", "tls", "reality")) { security = it }
                Spacer(Modifier.height(8.dp))
                Field("SNI / server name", sni, { sni = it })
                Spacer(Modifier.height(8.dp))
                if (network != "tcp") { Field("Host / service", host, { host = it }); Spacer(Modifier.height(8.dp)); Field("Path", path, { path = it }); Spacer(Modifier.height(8.dp)) }
                if (security == "tls") {
                    Field("ALPN (comma sep)", alpn, { alpn = it }); Spacer(Modifier.height(8.dp))
                    DropdownField("Fingerprint (uTLS)", fingerprint, listOf("chrome", "firefox", "safari", "ios", "edge", "none")) { fingerprint = it }
                }
                if (protocol == "vless" && security == "reality") {
                    Spacer(Modifier.height(8.dp)); Field("Public key (pbk)", publicKey, { publicKey = it }); Spacer(Modifier.height(8.dp))
                    Field("Short ID", shortId, { shortId = it }); Spacer(Modifier.height(8.dp)); Field("SpiderX", spiderX, { spiderX = it })
                }
                if (protocol == "vless") { Spacer(Modifier.height(8.dp)); Field("Flow (e.g. xtls-rprx-vision)", flow, { flow = it }) }
            }
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow insecure (skip cert check)", color = VpnBoxPalette.TextPrimary)
                    Spacer(Modifier.weight(1f))
                    Switch(checked = allowInsecure, onCheckedChange = { allowInsecure = it })
                }
                if (protocol in listOf("vless", "vmess", "trojan", "shadowsocks")) {
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Multiplexing (MUX)", color = VpnBoxPalette.TextPrimary)
                        Spacer(Modifier.weight(1f))
                        Switch(checked = mux, onCheckedChange = { mux = it })
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            NeonButton("Save", icon = Icons.Filled.Save, modifier = Modifier.fillMaxWidth()) {
                scope.launch {
                    if (address.isBlank() || port.toIntOrNull() == null) return@launch
                    val p = ServerProfile(
                        id = serverId ?: UUID.randomUUID().toString(),
                        name = name, protocol = protocol, address = address, port = port.toInt(),
                        uuid = uuid, password = password, username = username,
                        network = network, security = security, sni = sni, host = host, path = path,
                        alpn = alpn, fingerprint = fingerprint, flow = flow, publicKey = publicKey,
                        shortId = shortId, spiderX = spiderX, extra = extra,
                        allowInsecure = allowInsecure, muxEnabled = mux,
                        createdAt = System.currentTimeMillis(),
                    )
                    if (serverId != null) repo.add(p) else repo.add(p)
                    nav.popBackStack()
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier, label = { Text(label, fontSize = 12.sp, color = VpnBoxPalette.TextSecondary) },
        singleLine = true, shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary)
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownField(label: String, value: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
        OutlinedTextField(
            value = value, onValueChange = {}, readOnly = true, label = { Text(label, fontSize = 12.sp, color = VpnBoxPalette.TextSecondary) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) }, shape = RoundedCornerShape(14.dp),
            modifier = Modifier.menuAnchor().fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary)
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { opt ->
                DropdownMenuItem(text = { Text(opt) }, onClick = { onSelect(opt); expanded = false })
            }
        }
    }
}
