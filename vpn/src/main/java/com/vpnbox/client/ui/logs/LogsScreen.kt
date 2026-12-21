package com.vpnbox.client.ui.logs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.vpnbox.client.ui.components.GlassCard
import com.vpnbox.client.ui.components.NeonButton
import com.vpnbox.client.ui.components.ScreenScaffold
import com.vpnbox.client.ui.components.humanBytes
import com.vpnbox.client.vpn.VpnState
import kotlinx.coroutines.launch

@Composable
fun LogsScreen(nav: NavHostController) {
    val state by VpnState.state.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.logLines.size) {
        if (state.logLines.isNotEmpty()) scope.launch { listState.animateScrollToItem(state.logLines.lastIndex) }
    }

    ScreenScaffold(title = "Logs", nav = nav, showBack = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Traffic  ↓ ${humanBytes(state.downBytes)}  ↑ ${humanBytes(state.upBytes)}",
                    color = androidx.compose.ui.graphics.Color(0xFF9BA3AD), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { VpnState.clearLogs() }) {
                    Icon(Icons.Filled.DeleteSweep, null, tint = androidx.compose.ui.graphics.Color(0xFFFF4D5E), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp)); Text("Clear", color = androidx.compose.ui.graphics.Color(0xFFFF4D5E), fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            GlassCard(Modifier.fillMaxSize()) {
                if (state.logLines.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No logs yet — connect to a server.", color = androidx.compose.ui.graphics.Color(0xFF5A6169))
                    }
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                        items(state.logLines) { line ->
                            Text(line, color = logColor(line), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                                modifier = Modifier.padding(vertical = 1.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun logColor(line: String): Color = when {
    line.contains("ERROR", true) -> Color(0xFFFF4D5E)
    line.contains("WARNING", true) -> Color(0xFFFFB020)
    line.contains("Public IP") -> Color(0xFF39D98A)
    line.contains("Config check OK") -> Color(0xFF4DE8FF)
    else -> Color(0xFF9BA3AD)
}
