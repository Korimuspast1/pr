package com.dot.agent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.dot.agent.data.SettingsRepository
import com.dot.agent.ui.navigation.DotApp
import com.dot.agent.ui.navigation.Routes
import com.dot.agent.ui.theme.DotTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val startRoute = intent?.getStringExtra(EXTRA_ROUTE) ?: Routes.HOME
        setContent {
            DotTheme {
                DotApp(startRoute = startRoute)
                RequestMissingPermissions()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    companion object {
        const val EXTRA_ROUTE = "route"
    }
}

/**
 * Asks for microphone + notification permission on first launch.
 *
 * The overlay and accessibility permissions cannot be requested from code —
 * Android only lets the user grant those in Settings, so the Settings screen
 * deep-links there instead.
 */
@Composable
private fun RequestMissingPermissions() {
    val context = LocalContext.current
    val state by SettingsRepository.state.collectAsState()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    LaunchedEffect(state.settings.voiceInput) {
        val wanted = mutableListOf<String>()
        if (state.settings.voiceInput &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            wanted += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }
        if (wanted.isNotEmpty()) launcher.launch(wanted.toTypedArray())
    }
}