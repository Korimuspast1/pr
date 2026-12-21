package com.vpnbox.client.ui.qr

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import com.vpnbox.client.core.ConfigParser
import com.vpnbox.client.data.ServerProfile
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.ui.Routes
import com.vpnbox.client.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun QrScreen(nav: NavHostController, serverId: String?) {
    val context = LocalContext.current
    val repo = remember { ServerRepository(context) }
    val server by produceState<ServerProfile?>(null, serverId) {
        value = if (serverId != null) withContext(Dispatchers.IO) { repo.serverById(serverId) } else null
    }
    val link = server?.let { ConfigParser.toLink(it) } ?: ""
    val bitmap by produceState<Bitmap?>(null, link) {
        value = if (link.isNotBlank()) generateQr(link, 640) else null
    }

    ScreenScaffold(title = "Share", nav = nav, showBack = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(20.dp))
            Text(server?.displayName ?: "Server", color = Color(0xFFF2F4F6), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, fontSize = 18.sp)
            Spacer(Modifier.height(16.dp))
            GlassCard(Modifier.wrapContentSize()) {
                if (bitmap != null) {
                    Image(bitmap = bitmap!!.asImageBitmap(), contentDescription = "QR", modifier = Modifier.size(240.dp).clip(RoundedCornerShape(16.dp)))
                } else {
                    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) { Text("No server", color = Color(0xFF5A6169)) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Surface(color = Color(0xFF14161B), shape = RoundedCornerShape(14.dp)) {
                Text(link, color = Color(0xFF9BA3AD), fontSize = 11.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().padding(14.dp))
            }
            Spacer(Modifier.height(16.dp))
            NeonButton("Copy link", icon = Icons.Filled.ContentCopy, modifier = Modifier.fillMaxWidth()) {
                val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("vpn", link))
            }
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { nav.navigate(Routes.IMPORT) }, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF4DE8FF))) {
                Icon(Icons.Filled.QrCodeScanner, null); Spacer(Modifier.width(4.dp)); Text("Scan another")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

fun generateQr(content: String, size: Int): Bitmap {
    val matrix: BitMatrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        pixels[y * w + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
    }
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    return bmp
}
