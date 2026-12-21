package com.vpnbox.client.ui.importui

import android.Manifest
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.*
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.navigation.NavHostController
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.data.Subscription
import com.vpnbox.client.ui.components.*
import com.vpnbox.client.ui.theme.VpnBoxPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

@Composable
fun ImportScreen(nav: NavHostController) {
    val context = LocalContext.current
    val repo = remember { ServerRepository(context) }
    val scope = rememberCoroutineScope()

    var pasted by remember { mutableStateOf("") }
    var message by remember { mutableStateOf<String?>(null) }
    var scanMode by remember { mutableStateOf(false) }
    var camPerm by remember { mutableStateOf(false) }

    val camPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        camPerm = granted
        if (granted) scanMode = true
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText() }.getOrNull() ?: ""
            }
            val n = repo.importText(text)
            message = if (n > 0) "Imported $n server(s)" else "No parsable links found"
        }
    }

    fun onScanResult(raw: String) {
        scope.launch {
            val p = repo.importLink(raw)
            message = if (p != null) "Added: ${p.displayName}" else "Unsupported link"
            scanMode = false
        }
    }

    ScreenScaffold(title = "Import", nav = nav, showBack = true) {
        Column(Modifier.fillMaxSize().padding(horizontal = 18.dp).verticalScroll(rememberScrollState())) {
            MessageBar(message) { message = null }

            // Scan QR
            GlassCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.QrCodeScanner, null, tint = VpnBoxPalette.Neon, modifier = Modifier.size(26.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) { Text("Scan QR", color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold); Text("Camera barcode scanner", color = VpnBoxPalette.TextSecondary, fontSize = 12.sp) }
                    Switch(checked = scanMode, onCheckedChange = {
                        if (it) { if (camPerm) scanMode = true else camPermLauncher.launch(Manifest.permission.CAMERA) }
                        else scanMode = false
                    })
                }
            }
            AnimatedVisibility(scanMode) {
                Box(Modifier.fillMaxWidth().height(320.dp).padding(top = 12.dp).clip(RoundedCornerShape(18.dp))) {
                    if (camPerm) QrScanner(onScan = ::onScanResult)
                    else Text("Camera permission required", color = VpnBoxPalette.TextSecondary, modifier = Modifier.align(Alignment.Center))
                }
            }

            Spacer(Modifier.height(14.dp))
            // Paste
            GlassCard(Modifier.fillMaxWidth()) {
                Text("From clipboard / paste", color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pasted, onValueChange = { pasted = it }, modifier = Modifier.fillMaxWidth().height(120.dp),
                    placeholder = { Text("vless://…  vmess://…  trojan://…  ss://…  or a subscription body", color = VpnBoxPalette.TextDisabled) },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke, cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary)
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = {
                        scope.launch {
                            val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.text?.toString()
                            if (!clip.isNullOrBlank()) { pasted = clip; val n = repo.importText(clip); message = if (n > 0) "Imported $n" else "Nothing found" }
                            else message = "Clipboard empty"
                        }
                    }, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = VpnBoxPalette.Neon)) {
                        Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(4.dp)); Text("Paste from clipboard")
                    }
                    Spacer(Modifier.width(8.dp))
                    NeonButton("Import", onClick = {
                        scope.launch { val n = repo.importText(pasted); message = if (n > 0) "Imported $n server(s)" else "No parsable links" }
                    }, icon = Icons.Filled.Check, modifier = Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(14.dp))
            GlassCard(Modifier.fillMaxWidth()) {
                Text("From file", color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { fileLauncher.launch("*/*") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = VpnBoxPalette.Neon)) {
                    Icon(Icons.Filled.FileOpen, null); Spacer(Modifier.width(4.dp)); Text("Choose a .txt / subscription file")
                }
            }

            Spacer(Modifier.height(14.dp))
            SubscriptionBox(repo, scope, { message = it })

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SubscriptionBox(
    repo: ServerRepository,
    scope: kotlinx.coroutines.CoroutineScope,
    setMessage: (String) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var interval by remember { mutableStateOf("12") }
    var subs by remember { mutableStateOf(emptyList<Subscription>()) }
    LaunchedEffect(Unit) { subs = repo.allSubscriptions() }
    GlassCard(Modifier.fillMaxWidth()) {
        Text("Subscription", color = VpnBoxPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = name, onValueChange = { name = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Name (optional)", color = VpnBoxPalette.TextDisabled) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = tfColors())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = url, onValueChange = { url = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("https://…/subscribe", color = VpnBoxPalette.TextDisabled) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = tfColors())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = interval, onValueChange = { interval = it }, modifier = Modifier.fillMaxWidth(), placeholder = { Text("Update interval (hours)", color = VpnBoxPalette.TextDisabled) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = tfColors())
        Spacer(Modifier.height(10.dp))
        NeonButton(
            "Add & update now",
            onClick = {
                scope.launch {
                    if (url.isBlank()) { setMessage("URL required"); return@launch }
                    val sub = repo.addSubscription(name, url, interval.toIntOrNull() ?: 12)
                    val res = repo.updateSubscription(sub)
                    subs = repo.allSubscriptions()
                    setMessage(if (res.isSuccess) "Imported ${res.getOrDefault(0)} server(s)" else "Failed: ${res.exceptionOrNull()?.message}")
                }
            },
            icon = Icons.Filled.CloudDownload,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        subs.forEach { s ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.name, color = VpnBoxPalette.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("${s.lastServerCount} servers · ${if (s.lastError.isNotBlank()) s.lastError else "ok"}", color = VpnBoxPalette.TextSecondary, fontSize = 11.sp)
                }
                TextButton(onClick = { scope.launch { repo.updateSubscription(s); subs = repo.allSubscriptions(); setMessage("Updated") } }) { Text("Update", color = VpnBoxPalette.Neon, fontSize = 12.sp) }
                TextButton(onClick = { scope.launch { repo.deleteSubscription(s.id); subs = repo.allSubscriptions() } }) { Text("Del", color = VpnBoxPalette.Danger, fontSize = 12.sp) }
            }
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
private fun QrScanner(onScan: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    var done by remember { mutableStateOf(false) }
    val executor = remember { ContextCompat.getMainExecutor(context) }
    AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize()) { pv ->
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(pv.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(Executors.newSingleThreadExecutor()) { proxy ->
                if (done) { proxy.close(); return@setAnalyzer }
                val media = proxy.image
                if (media != null) {
                    val input = InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees)
                    BarcodeScanning.getClient().process(input)
                        .addOnSuccessListener { list: List<Barcode> ->
                            list.firstOrNull()?.rawValue?.let { raw ->
                                done = true
                                onScan(raw)
                            }
                        }
                        .addOnCompleteListener { proxy.close() }
                } else proxy.close()
            }
            runCatching { provider.unbindAll(); provider.bindToLifecycle(lifecycleOwner, androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis) }
        }, executor)
    }
}

@Composable
private fun tfColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = VpnBoxPalette.Neon, unfocusedBorderColor = VpnBoxPalette.Stroke,
    cursorColor = VpnBoxPalette.Neon, focusedTextColor = VpnBoxPalette.TextPrimary, unfocusedTextColor = VpnBoxPalette.TextPrimary
)
