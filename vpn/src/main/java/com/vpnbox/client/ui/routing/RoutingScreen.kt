package com.vpnbox.client.ui.routing

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.vpnbox.client.data.RoutingRule
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.ui.Routes
import com.vpnbox.client.ui.components.*
import com.vpnbox.client.ui.theme.VpnBoxPalette
import kotlinx.coroutines.launch

@Composable
fun RoutingScreen(nav: NavHostController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { ServerRepository(context) }
    val rules by repo.routingRules.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var showAdd by remember { mutableStateOf(false) }

    ScreenScaffold(title = "Routing", nav = nav, showBack = true,
        fab = { FloatingActionButton(onClick = { showAdd = true }, containerColor = VpnBoxPalette.Neon, contentColor = VpnBoxPalette.Black) { Icon(Icons.Filled.Add, "Add") } }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text("Custom routing rules", color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("Rules are applied on top of the routing preset chosen in Settings. Domain/prefix/geo/site matches send traffic to Proxy, Direct, or Block.", color = VpnBoxPalette.TextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { nav.navigate(Routes.SETTINGS) }) { Text("Open routing preset →", color = VpnBoxPalette.Neon, fontSize = 12.sp) }
            }
            Spacer(Modifier.height(12.dp))
            if (rules.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("No custom rules yet.", color = VpnBoxPalette.TextSecondary)
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                    items(rules, key = { it.id }) { r ->
                        RuleCard(r,
                            onToggle = { scope.launch { repo.addRule(r.copy(enabled = !r.enabled)) } },
                            onDelete = { scope.launch { repo.deleteRule(r.id) } })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showAdd) AddRuleDialog(
        onDismiss = { showAdd = false },
        onAdd = { rule -> scope.launch { repo.addRule(rule) }; showAdd = false }
    )
}

@Composable
private fun RuleCard(rule: RoutingRule, onToggle: () -> Unit, onDelete: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val outColor = when (rule.outbound) {
                "proxy" -> VpnBoxPalette.Neon
                "block" -> VpnBoxPalette.Danger
                else -> VpnBoxPalette.Success
            }
            Surface(color = outColor.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
                Text(rule.outbound.uppercase(), fontSize = 10.sp, color = outColor, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                val desc = rule.domainSuffix.takeIf { it.isNotBlank() }?.let { "suffix: $it" }
                    ?: rule.domainKeyword.takeIf { it.isNotBlank() }?.let { "kw: $it" }
                    ?: rule.domainExact.takeIf { it.isNotBlank() }?.let { "= $it" }
                    ?: rule.ipCidr.takeIf { it.isNotBlank() }?.let { "ip: $it" }
                    ?: rule.geosite.takeIf { it.isNotBlank() }?.let { "geosite: $it" }
                    ?: rule.geoip.takeIf { it.isNotBlank() }?.let { "geoip: $it" }
                    ?: rule.port.takeIf { it.isNotBlank() }?.let { "port: $it" }
                    ?: rule.packageName.takeIf { it.isNotBlank() }?.let { "pkg: $it" }
                    ?: "—"
                Text(desc, color = VpnBoxPalette.TextPrimary, fontSize = 13.sp, maxLines = 2)
            }
            Switch(checked = rule.enabled, onCheckedChange = { onToggle() })
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, null, tint = VpnBoxPalette.Danger, modifier = Modifier.size(18.dp)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddRuleDialog(onDismiss: () -> Unit, onAdd: (RoutingRule) -> Unit) {
    var outbound by remember { mutableStateOf("proxy") }
    var type by remember { mutableStateOf("domainSuffix") }
    var value by remember { mutableStateOf("") }
    val types = listOf("domainSuffix", "domainKeyword", "domainExact", "ipCidr", "geosite", "geoip", "port", "packageName")
    AlertDialog(
        onDismissRequest = onDismiss, confirmButton = {
            Button(onClick = {
                val v = value.trim()
                if (v.isBlank()) return@Button
                val rule = RoutingRule(outbound = outbound, enabled = true).let {
                    when (type) {
                        "domainSuffix" -> it.copy(domainSuffix = v)
                        "domainKeyword" -> it.copy(domainKeyword = v)
                        "domainExact" -> it.copy(domainExact = v)
                        "ipCidr" -> it.copy(ipCidr = v)
                        "geosite" -> it.copy(geosite = v)
                        "geoip" -> it.copy(geoip = v)
                        "port" -> it.copy(port = v)
                        else -> it.copy(packageName = v)
                    }
                }
                onAdd(rule)
            }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VpnBoxPalette.Neon, contentColor = VpnBoxPalette.Black)) { Text("Add", fontWeight = FontWeight.Bold) }
        }, dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = VpnBoxPalette.TextSecondary) } },
        title = { Text("New rule", color = VpnBoxPalette.TextPrimary) },
        text = {
            Column {
                DropdownMenuField("Outbound", outbound, listOf("proxy", "direct", "block")) { outbound = it }
                Spacer(Modifier.height(8.dp))
                DropdownMenuField("Match", type, types) { type = it }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text("Value", color = VpnBoxPalette.TextSecondary) }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), colors = tf())
            }
        }, containerColor = VpnBoxPalette.Surface
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownMenuField(label: String, value: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
        OutlinedTextField(value = value, onValueChange = {}, readOnly = true, label = { Text(label, fontSize = 12.sp, color = VpnBoxPalette.TextSecondary) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) }, shape = RoundedCornerShape(14.dp), modifier = Modifier.menuAnchor().fillMaxWidth(),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary))
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { opt -> DropdownMenuItem(text = { Text(opt) }, onClick = { onSelect(opt); expanded = false }) }
        }
    }
}

@Composable
private fun tf() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary
)
