package com.vpnbox.client.ui.components

import android.graphics.Color as AndroidColor
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.times
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.vpnbox.client.data.ServerProfile
import com.vpnbox.client.ui.Routes
import com.vpnbox.client.ui.theme.VpnBoxPalette
import kotlinx.coroutines.delay

/* ----------------------------------------------------------- background */

@Composable
fun AnimatedBackground() {
    val transition = rememberInfiniteTransition(label = "bg")
    val o1 by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(13000), RepeatMode.Reverse), label = "o1")
    val o2 by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(17000), RepeatMode.Reverse), label = "o2")
    val o3 by transition.animateFloat(0.3f, 1f, infiniteRepeatable(tween(9000), RepeatMode.Reverse), label = "o3")

    Box(Modifier.fillMaxSize()) {
        CanvasBackground(o1, o2, o3)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.42f)))
        // subtle vignette
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(
            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
            center = Offset(0.5f, 0.4f), radius = 1.1f
        )))
    }
}

@Composable
private fun CanvasBackground(o1: Float, o2: Float, o3: Float) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize().blur(70.dp)) {
        val w = size.width
        val h = size.height
        drawRect(Brush.linearGradient(
            colors = listOf(
                Color(0xFF0A1130), Color(0xFF241B4D).copy(alpha = 0.8f), VpnBoxPalette.Neon.copy(alpha = 0.22f)
            ),
            start = Offset(w * o1, 0f), end = Offset(w * (1 - o2), h)
        ))
        drawCircle(VpnBoxPalette.Neon.copy(alpha = 0.20f), radius = w * 0.45f, center = Offset(w * (0.15f + 0.7f * o1), h * (0.2f + 0.5f * o2)))
        drawCircle(Color(0xFF7C5CFF).copy(alpha = 0.18f), radius = w * 0.5f, center = Offset(w * (0.7f + 0.2f * o2), h * (0.6f + 0.3f * o3)))
        drawCircle(VpnBoxPalette.Success.copy(alpha = 0.12f), radius = w * 0.35f, center = Offset(w * (0.5f + 0.3f * o3), h * (0.85f)))
    }
}

/* ------------------------------------------------------------- scaffold */

@Composable
fun ScreenScaffold(
    title: String,
    nav: NavHostController,
    showBack: Boolean = false,
    fab: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        AnimatedBackground()
        Column(Modifier.fillMaxSize()) {
            TopBar(title = title, showBack = showBack) { nav.popBackStack() }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            VpnNavBar(nav)
        }
        if (fab != null) {
            Box(Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 92.dp)) { fab() }
        }
    }
}

@Composable
private fun TopBar(title: String, showBack: Boolean, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AnimatedVisibility(showBack) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = VpnBoxPalette.Neon) }
        }
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun VpnNavBar(nav: NavHostController) {
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination?.route
    Surface(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
        color = VpnBoxPalette.Surface.copy(alpha = 0.7f),
    ) {
        Row(
            Modifier.fillMaxWidth().border(1.dp, VpnBoxPalette.Neon.copy(alpha = 0.12f), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            NavItem(Routes.HOME, Icons.Filled.Home, "Home", current, nav)
            NavItem(Routes.SUBSCRIPTIONS, Icons.Filled.Subscriptions, "Subs", current, nav)
            NavItem(Routes.ROUTING, Icons.Filled.AltRoute, "Routes", current, nav)
            NavItem(Routes.SETTINGS, Icons.Filled.Settings, "Settings", current, nav)
            NavItem(Routes.LOGS, Icons.Filled.Article, "Logs", current, nav)
        }
    }
}

@Composable
private fun RowScope.NavItem(route: String, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, current: String?, nav: NavHostController) {
    val selected = current == route
    val color = if (selected) VpnBoxPalette.Neon else VpnBoxPalette.TextDisabled
    val scale by animateFloatAsState(if (selected) 1.08f else 1f, tween(220), label = "navscale")
    Column(Modifier.weight(1f).clickable { if (!selected) nav.navigate(route) { popUpTo(Routes.HOME) { inclusive = false } ; launchSingleTop = true } },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, tint = color, modifier = Modifier.size(24.dp * scale))
        Spacer(Modifier.height(2.dp))
        Text(label, fontSize = 10.sp, color = color, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/* --------------------------------------------------------------- glass */

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.then(Modifier.clip(RoundedCornerShape(22.dp))),
        shape = RoundedCornerShape(22.dp),
        color = VpnBoxPalette.Surface.copy(alpha = 0.55f),
        shadowElevation = 0.dp,
    ) {
        Column(Modifier.border(1.dp, VpnBoxPalette.Neon.copy(alpha = 0.12f), RoundedCornerShape(22.dp)).padding(16.dp), content = content)
    }
}

@Composable
fun NeonButton(
    text: String,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    enabled: Boolean = true,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit,
) {
    val color = if (danger) VpnBoxPalette.Danger else VpnBoxPalette.Neon
    Button(
        onClick = onClick, modifier = modifier.fillMaxWidth(),
        enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = VpnBoxPalette.Black, disabledContainerColor = VpnBoxPalette.Stroke)
    ) {
        icon?.let { Icon(it, null, tint = VpnBoxPalette.Black) }
        Spacer(Modifier.width(6.dp))
        Text(text, fontWeight = FontWeight.Bold, color = if (enabled) VpnBoxPalette.Black else VpnBoxPalette.TextDisabled)
    }
}

@Composable
fun ProtocolBadge(protocol: String) {
    val (c, label) = protocolColor(protocol)
    Surface(color = c.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
        Text(label.uppercase(), fontSize = 10.sp, color = c, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

fun protocolColor(protocol: String): Pair<Color, String> = when (protocol.lowercase()) {
    "vless" -> VpnBoxPalette.Neon to "VLESS"
    "vmess" -> VpnBoxPalette.Success to "VMess"
    "trojan" -> VpnBoxPalette.Warning to "Trojan"
    "shadowsocks" -> VpnBoxPalette.Danger to "SS"
    "socks" -> Color(0xFF9B7CFF) to "SOCKS"
    "http" -> Color(0xFF9B7CFF) to "HTTP"
    "hysteria2" -> Color(0xFF4DE8FF) to "HY2"
    "tuic" -> Color(0xFF4DE8FF) to "TUIC"
    "wireguard" -> Color(0xFF39D98A) to "WG"
    "anytls" -> VpnBoxPalette.Warning to "AnyTLS"
    else -> VpnBoxPalette.TextSecondary to protocol
}

/* --------------------------------------------------------- server card */

@Composable
fun ServerCard(
    server: ServerProfile,
    selectedId: String?,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val (c, _) = protocolColor(server.protocol)
    val isSelected = selectedId == server.id
    GlassCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(c.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Filled.SignalWifi4Bar, null, tint = c, modifier = Modifier.size(22.dp)) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(server.displayName.ifBlank { "${server.protocol} ${server.address}" },
                    color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProtocolBadge(server.protocol)
                    Spacer(Modifier.width(6.dp))
                    Text("${server.address}:${server.port}", fontSize = 11.sp, color = VpnBoxPalette.TextSecondary, maxLines = 1)
                    if (server.pingMs >= 0) {
                        Spacer(Modifier.width(6.dp))
                        val pingColor = when {
                            server.pingMs < 200 -> VpnBoxPalette.Success
                            server.pingMs < 600 -> VpnBoxPalette.Warning
                            else -> VpnBoxPalette.Danger
                        }
                        Text("${server.pingMs}ms", fontSize = 11.sp, color = pingColor, fontWeight = FontWeight.Medium)
                    }
                }
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(if (server.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    "favorite", tint = if (server.isFavorite) VpnBoxPalette.Danger else VpnBoxPalette.TextDisabled)
            }
            IconButton(onClick = onConnect) {
                val connected = isSelected
                Icon(if (connected) Icons.Filled.Stop else Icons.Filled.PlayArrow, "connect",
                    tint = if (connected) VpnBoxPalette.Danger else VpnBoxPalette.Neon)
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onEdit) { Icon(Icons.Filled.Edit, null, tint = VpnBoxPalette.TextSecondary, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Edit", color = VpnBoxPalette.TextSecondary, fontSize = 12.sp) }
            TextButton(onClick = onShare) { Icon(Icons.Filled.QrCode, null, tint = VpnBoxPalette.TextSecondary, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("QR", color = VpnBoxPalette.TextSecondary, fontSize = 12.sp) }
            TextButton(onClick = onDelete) { Icon(Icons.Filled.Delete, null, tint = VpnBoxPalette.Danger, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Del", color = VpnBoxPalette.Danger, fontSize = 12.sp) }
        }
    }
}

/* -------------------------------------------------------------- helpers */

fun humanBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val u = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes / 1024.0
    var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    return "%.1f %s".format(v, u[i])
}

/** Traffic formatting used by subscription quota displays. */
fun formatTraffic(bytes: Long): String = humanBytes(bytes)

/** Convert a byte count into a scale-appropriate speed string. */

fun tintInt(): Int = VpnBoxPalette.Neon.toArgb()
