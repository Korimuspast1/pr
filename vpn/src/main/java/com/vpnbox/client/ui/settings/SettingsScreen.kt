package com.vpnbox.client.ui.settings

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.data.SettingsRepository
import com.vpnbox.client.ui.components.*
import com.vpnbox.client.ui.theme.VpnBoxPalette
import com.vpnbox.client.work.SubscriptionWorker
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(nav: NavHostController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settingsRepo = remember { SettingsRepository(context) }
    val settings by settingsRepo.settings.collectAsState(initial = SettingsRepository.Settings())
    val scope = rememberCoroutineScope()

    var mtuLocal by remember(settings.mtu) { mutableStateOf(settings.mtu.toFloat()) }
    var showApps by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val repo = ServerRepository(context)
                context.contentResolver.openOutputStream(uri)?.use { it.write(repo.exportBackup().toByteArray()) }
            }.onSuccess { msg = "Backup saved" }.onFailure { msg = "Backup failed: ${it.message}" }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val repo = ServerRepository(context)
            val text = runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }.getOrNull() ?: ""
            val n = repo.importBackup(text)
            msg = "Restored $n server(s)"
        }
    }

    LaunchedEffect(settings.autoUpdateSubscriptions) {
        if (settings.autoUpdateSubscriptions) SubscriptionWorker.schedule(context) else SubscriptionWorker.cancel(context)
    }

    ScreenScaffold(title = "Settings", nav = nav, showBack = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp).verticalScroll(rememberScrollState())) {
            MessageBar(msg) { msg = null }

            Section("Connection") {
                ToggleRow("TUN / VPN mode", "Route all device traffic through the tunnel", settings.tunEnabled) {
                    scope.launch { settingsRepo.setTunEnabled(!settings.tunEnabled) }
                }
                if (settings.tunEnabled) {
                    ToggleRow("IPv6", "Route IPv6 traffic", settings.ipv6Enabled) {
                        scope.launch { settingsRepo.setIpv6(!settings.ipv6Enabled) }
                    }
                    DropdownRow("TUN stack", settings.tunStack.name.lowercase(), listOf("system", "gvisor", "mixed")) { v ->
                        scope.launch { settingsRepo.setTunStack(SettingsRepository.TunStack.valueOf(v.uppercase())) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("MTU: ${mtuLocal.toInt()}", color = VpnBoxPalette.TextSecondary, fontSize = 12.sp)
                    Slider(value = mtuLocal, onValueChange = { mtuLocal = it }, valueRange = 576f..9000f, steps = 168,
                        onValueChangeFinished = { scope.launch { settingsRepo.setMtu(mtuLocal.toInt()) } },
                        colors = SliderDefaults.colors(thumbColor = VpnBoxPalette.Neon, activeTrackColor = VpnBoxPalette.Neon))
                    ToggleRow("Sniffing", "Detect real destination domains", settings.sniffingEnabled) {
                        scope.launch { settingsRepo.setSniffing(!settings.sniffingEnabled) }
                    }
                    ToggleRow("Kill switch", "Block traffic if VPN drops", settings.killSwitch) {
                        scope.launch { settingsRepo.setKillSwitch(!settings.killSwitch) }
                    }
                }
            }

            Section("Routing") {
                DropdownRow("Routing mode", settings.routingMode.name.lowercase(),
                    listOf("global", "bypass_lan", "bypass_mainland", "direct", "custom")) { v ->
                        scope.launch { settingsRepo.setRoutingMode(SettingsRepository.RoutingMode.valueOf(v.uppercase())) }
                    }
                DropdownRow("Per-app proxy", settings.perAppMode.name.lowercase(), listOf("none", "include", "exclude")) { v ->
                    scope.launch { settingsRepo.setPerAppMode(SettingsRepository.PerAppMode.valueOf(v.uppercase())) }
                }
                if (settings.perAppMode != SettingsRepository.PerAppMode.NONE) {
                    Row(Modifier.fillMaxWidth().clickable { showApps = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Apps, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Select apps (${settings.perAppPackages.size})", color = VpnBoxPalette.TextPrimary)
                            Text("Include = proxy only these, Exclude = proxy all except these", color = VpnBoxPalette.TextSecondary, fontSize = 12.sp)
                        }
                        Icon(Icons.Filled.ChevronRight, null, tint = VpnBoxPalette.TextDisabled)
                    }
                }
            }

            Section("DNS") {
                TextRow("Local DNS", settings.dnsLocal) { v -> scope.launch { settingsRepo.setDnsLocal(v) } }
                TextRow("Remote DoH", settings.dnsRemote) { v -> scope.launch { settingsRepo.setDnsRemote(v) } }
                ToggleRow("FakeIP", "Use 198.18.0.0/15 fake address range", settings.dnsFakeEnabled) {
                    scope.launch { settingsRepo.setDnsFake(!settings.dnsFakeEnabled) }
                }
                TextRow("Hosts (optional)", if (settings.hosts.isBlank()) "domain ip per line" else settings.hosts, singleLine = false) { v ->
                    scope.launch { settingsRepo.setHosts(v) }
                }
            }

            Section("Local proxy (SOCKS/HTTP)") {
                TextRow("SOCKS port", settings.socksPort.toString()) { v -> v.toIntOrNull()?.let { n -> scope.launch { settingsRepo.setSocksPort(n) } } }
                TextRow("HTTP port", settings.httpPort.toString()) { v -> v.toIntOrNull()?.let { n -> scope.launch { settingsRepo.setHttpPort(n) } } }
                ToggleRow("Allow LAN access", "Expose the proxy to the local network", settings.allowLanAccess) {
                    scope.launch { settingsRepo.setAllowLan(!settings.allowLanAccess) }
                }
            }

            Section("Misc") {
                ToggleRow("Auto-connect on boot", "Reconnect the selected server after restart", settings.autoConnectOnBoot) {
                    scope.launch { settingsRepo.setAutoBoot(!settings.autoConnectOnBoot) }
                }
                ToggleRow("Auto-update subscriptions", "Periodic background refresh", settings.autoUpdateSubscriptions) {
                    scope.launch { settingsRepo.setAutoUpdate(!settings.autoUpdateSubscriptions) }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Backup, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Backup / restore", color = VpnBoxPalette.TextPrimary, modifier = Modifier.weight(1f))
                    TextButton(onClick = { exportLauncher.launch("vpnbox-backup.json") }) { Text("Export", color = VpnBoxPalette.Neon, fontSize = 12.sp) }
                    TextButton(onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) }) { Text("Import", color = VpnBoxPalette.Neon, fontSize = 12.sp) }
                }
                ToggleRow("Dark theme", "Anime dark UI", settings.themeDark) {
                    scope.launch { settingsRepo.setThemeDark(!settings.themeDark) }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    if (showApps) AppPickerDialog(initial = settings.perAppPackages.toList(),
        onDismiss = { showApps = false },
        onSave = { selected -> scope.launch { settingsRepo.setPerAppPackages(selected.toSet()) }; showApps = false })
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title.uppercase(), color = VpnBoxPalette.Neon, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp))
    GlassCard(Modifier.fillMaxWidth()) { Column { content() } }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun ToggleRow(label: String, desc: String, checked: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label, color = VpnBoxPalette.TextPrimary); Text(desc, color = VpnBoxPalette.TextSecondary, fontSize = 12.sp) }
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownRow(label: String, value: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = VpnBoxPalette.TextPrimary, modifier = Modifier.weight(1f))
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
            Surface(color = VpnBoxPalette.Stroke.copy(alpha = 0.5f), shape = RoundedCornerShape(10.dp), modifier = Modifier.menuAnchor().width(140.dp)) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(value, color = VpnBoxPalette.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    ExposedDropdownMenuDefaults.TrailingIcon(expanded)
                }
            }
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { opt -> DropdownMenuItem(text = { Text(opt) }, onClick = { onSelect(opt); expanded = false }) }
            }
        }
    }
}

@Composable
private fun TextRow(label: String, value: String, singleLine: Boolean = true, onCommit: (String) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var text by remember(value) { mutableStateOf(value) }
    if (!editing) {
        Row(Modifier.fillMaxWidth().clickable { editing = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = VpnBoxPalette.TextPrimary, modifier = Modifier.weight(1f))
            Text(value, color = VpnBoxPalette.TextSecondary, fontSize = 13.sp)
        }
    } else {
        OutlinedTextField(
            value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
            singleLine = singleLine, shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary),
            trailingIcon = { IconButton(onClick = { onCommit(text); editing = false }) { Icon(Icons.Filled.Check, null, tint = VpnBoxPalette.Neon) } }
        )
    }
}

@Composable
private fun MessageBar(message: String?, onDismiss: () -> Unit) {
    AnimatedVisibility(message != null) {
        message?.let {
            Surface(color = VpnBoxPalette.Neon.copy(alpha = 0.14f), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(it, color = VpnBoxPalette.Neon, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(16.dp)) }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AppPickerDialog(initial: List<String>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pm = remember { context.packageManager }
    val apps = remember {
        pm.getInstalledApplications(PackageManager.GET_META_DATA)
            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 || (it.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 }
            .map { it.packageName to (pm.getApplicationLabel(it).toString()) }
            .sortedBy { it.second.lowercase() }
    }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>().apply { addAll(initial) } }
    val filtered = apps.filter { it.first.contains(query, true) || it.second.contains(query, true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { Button(onClick = { onSave(selected.toList()) }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VpnBoxPalette.Neon, contentColor = VpnBoxPalette.Black)) { Text("Save", fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = VpnBoxPalette.TextSecondary) } },
        title = { Text("Select apps", color = VpnBoxPalette.TextPrimary) },
        text = {
            Column {
                OutlinedTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Search", color = VpnBoxPalette.TextDisabled) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary))
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    items(filtered, key = { it.first }) { (pkg, label) ->
                        Row(Modifier.fillMaxWidth().clickable { if (selected.contains(pkg)) selected.remove(pkg) else selected.add(pkg) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = selected.contains(pkg), onCheckedChange = { if (it) selected.add(pkg) else selected.remove(pkg) })
                            Spacer(Modifier.width(8.dp))
                            Column { Text(label, color = VpnBoxPalette.TextPrimary, fontSize = 13.sp); Text(pkg, color = VpnBoxPalette.TextSecondary, fontSize = 11.sp) }
                        }
                    }
                }
            }
        }, containerColor = VpnBoxPalette.Surface
    )
}
