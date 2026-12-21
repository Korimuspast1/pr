package com.vpnbox.client.ui.subscriptions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.item
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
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
import com.vpnbox.client.data.Subscription
import com.vpnbox.client.ui.components.*
import com.vpnbox.client.ui.theme.VpnBoxPalette
import com.vpnbox.client.ui.components.formatTraffic
import kotlinx.coroutines.launch

@Composable
fun SubscriptionsScreen(nav: NavHostController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val repo = remember { ServerRepository(context) }
    val subs by repo.subscriptions.collectAsState(initial = emptyList())
    val scope = rememberCoroutineScope()
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("12") }
    var message by remember { mutableStateOf<String?>(null) }

    ScreenScaffold(title = "Subscriptions", nav = nav, showBack = true,
        fab = { FloatingActionButton(onClick = { showAdd = true }, containerColor = VpnBoxPalette.Neon, contentColor = VpnBoxPalette.Black) { Icon(Icons.Filled.Add, "Add") } }
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            MessageBar(message) { message = null }
            if (subs.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No subscriptions yet. Add one to auto-import server lists.", color = VpnBoxPalette.TextSecondary)
                }
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(subs, key = { it.id }) { s ->
                    SubCard(s, onUpdate = { scope.launch { val r = repo.updateSubscription(s); message = if (r.isSuccess) "Imported ${r.getOrDefault(0)}" else "Failed: ${r.exceptionOrNull()?.message}" } },
                        onDelete = { scope.launch { repo.deleteSubscription(s.id) } })
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }

    if (showAdd) {
        AlertDialog(onDismissRequest = { showAdd = false }, confirmButton = {
            NeonButtonButton("Add & update", onClick = {
                scope.launch {
                    if (url.isBlank()) { message = "URL required"; return@launch }
                    val sub = repo.addSubscription(name, url, interval.toIntOrNull() ?: 12)
                    val r = repo.updateSubscription(sub)
                    message = if (r.isSuccess) "Imported ${r.getOrDefault(0)} server(s)" else "Failed: ${r.exceptionOrNull()?.message}"
                    showAdd = false
                }
            })
        }, dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel", color = VpnBoxPalette.TextSecondary) } },
            title = { Text("New subscription", color = VpnBoxPalette.TextPrimary) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name", color = VpnBoxPalette.TextSecondary) }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), colors = tf())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL", color = VpnBoxPalette.TextSecondary) }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), colors = tf())
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = interval, onValueChange = { interval = it }, label = { Text("Update interval (h)", color = VpnBoxPalette.TextSecondary) }, modifier = Modifier.fillMaxWidth(), singleLine = true, shape = RoundedCornerShape(14.dp), colors = tf())
                }
            }, containerColor = VpnBoxPalette.Surface)
    }
}

@Composable
private fun SubCard(s: Subscription, onUpdate: () -> Unit, onDelete: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(VpnBoxPalette.Neon.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Subscriptions, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(s.name, color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                val info = buildString {
                    append("${s.lastServerCount} servers")
                    if (s.userInfoTotal > 0) append(" · ${formatTraffic(s.userInfoDownload)}/${formatTraffic(s.userInfoTotal)}")
                    if (s.userInfoExpire > 0) append(" · expires ${java.text.SimpleDateFormat("yyyy-MM-dd").format(java.util.Date(s.userInfoExpire * 1000))}")
                }
                Text(info, color = VpnBoxPalette.TextSecondary, fontSize = 12.sp)
                if (s.lastError.isNotBlank()) Text(s.lastError, color = VpnBoxPalette.Danger, fontSize = 11.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onUpdate) { Icon(Icons.Filled.CloudDownload, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Update", color = VpnBoxPalette.Neon, fontSize = 12.sp) }
            TextButton(onClick = onDelete) { Icon(Icons.Filled.Delete, null, tint = VpnBoxPalette.Danger, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Delete", color = VpnBoxPalette.Danger, fontSize = 12.sp) }
        }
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
private fun NeonButtonButton(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = VpnBoxPalette.Neon, contentColor = VpnBoxPalette.Black)) {
        Text(text, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun tf() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary
)
