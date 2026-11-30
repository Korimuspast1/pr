package com.scanner.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.scanner.app.ar.ArSessionManager
import com.scanner.app.ui.components.PillButton
import com.scanner.app.ui.navigation.ScannerNavHost
import com.scanner.app.ui.theme.MonoScanPalette
import com.scanner.app.ui.theme.MonoScanTheme
import com.scanner.app.ui.icons.ScanIcons

/**
 * Single activity host. Requests camera permission, probes ARCore availability
 * up-front (with an install prompt) and then hands off to the Compose nav graph.
 */
class MainActivity : ComponentActivity() {

    private var cameraGranted by mutableStateOf(false)
    private var permissionDenied by mutableStateOf(false)
    private var arCoreMessage by mutableStateOf<String?>(null)
    private var arSessionManager: ArSessionManager? = null

    private val cameraPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        cameraGranted = granted
        permissionDenied = !granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.BLACK

        arSessionManager = ArSessionManager(this) { _, _, _ -> }

        cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

        setContent {
            MonoScanTheme(useDarkTheme = true) {
                Box(modifier = Modifier.fillMaxSize().background(MonoScanPalette.Black)) {
                    when {
                        !cameraGranted -> PermissionGate(
                            denied = permissionDenied,
                            onRequest = { cameraPermission.launch(Manifest.permission.CAMERA) },
                        )
                        else -> ScannerNavHost()
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (cameraGranted) checkArCore()
    }

    /** ARCore install/update flow must be triggered from onResume. */
    private fun checkArCore() {
        val manager = arSessionManager ?: return
        try {
            when (manager.checkSupport(this)) {
                ArSessionManager.Support.NEEDS_INSTALL -> {
                    arCoreMessage = null
                }
                ArSessionManager.Support.UNSUPPORTED_DEVICE -> {
                    arCoreMessage = "This device is not on the ARCore supported list, " +
                        "so live depth tracking is unavailable."
                }
                else -> arCoreMessage = null
            }
        } catch (e: Exception) {
            arCoreMessage = ArSessionManager.describeError(e)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        arSessionManager?.onDestroy()
    }
}

@Composable
private fun PermissionGate(denied: Boolean, onRequest: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
    ) {
        Text(
            "CAMERA ACCESS",
            color = MonoScanPalette.TextPrimary,
            fontSize = 18.sp,
            letterSpacing = 3.sp,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (denied) {
                "Camera permission is required to capture depth frames. " +
                    "You can enable it later in Settings → Apps → Scanner → Permissions."
            } else {
                "Scanner uses the camera and ARCore depth API to reconstruct " +
                    "rooms and objects as 3D meshes on-device. Nothing is uploaded."
            },
            color = MonoScanPalette.TextSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )
        Spacer(Modifier.height(28.dp))
        PillButton(
            label = if (denied) "Open settings" else "Allow camera",
            onClick = onRequest,
            icon = ScanIcons.Bolt,
            filled = true,
        )
    }
}
