package com.dotsagent.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.dotsagent.ai.service.AgentForegroundService
import com.dotsagent.ai.ui.screens.HomeScreen
import com.dotsagent.ai.ui.screens.SettingsScreen
import com.dotsagent.ai.ui.theme.Gemini2026Theme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        val app = application as DotsApplication
        app.agentController.onMinimizeMainAppForExecution = {
            runOnUiThread {
                runCatching { moveTaskToBack(true) }
            }
        }

        setContent {
            Gemini2026Theme {
                val scope = rememberCoroutineScope()
                val settings by app.settingsRepository.settings.collectAsState()
                val isOverlayShowing by app.overlayController.isShowing.collectAsState()

                var inSettings by remember { mutableStateOf(false) }
                var openAddProviderOnSettings by remember { mutableStateOf(false) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { /* statuses auto-refresh on resume */ }

                val requestRuntimePerms = {
                    val perms = buildList {
                        add(Manifest.permission.RECORD_AUDIO)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    permissionLauncher.launch(perms.toTypedArray())
                }

                // Keep floating bubble state synced if overlay permission already granted
                LaunchedEffect(settings.floatingBubbleEnabled) {
                    if (settings.floatingBubbleEnabled && Settings.canDrawOverlays(this@MainActivity)) {
                        AgentForegroundService.startOrUpdate(
                            this@MainActivity,
                            "Плавающий кружок активен на экране"
                        )
                        app.overlayController.showBubble(expandImmediately = false)
                    }
                }

                if (inSettings) {
                    BackHandler {
                        inSettings = false
                    }
                    SettingsScreen(
                        repository = app.settingsRepository,
                        openAddProviderInitially = openAddProviderOnSettings,
                        onToggleFloatingBubble = { enable ->
                            scope.launch {
                                app.settingsRepository.updateSettings {
                                    it.copy(floatingBubbleEnabled = enable)
                                }
                                if (enable && Settings.canDrawOverlays(this@MainActivity)) {
                                    AgentForegroundService.startOrUpdate(
                                        this@MainActivity,
                                        "Плавающий кружок активен на экране"
                                    )
                                    app.overlayController.showBubble(expandImmediately = false)
                                } else {
                                    app.overlayController.hideBubble()
                                    AgentForegroundService.updateIdleOrStop(this@MainActivity)
                                }
                            }
                        },
                        onRequestRuntimePermissions = requestRuntimePerms,
                        onBack = { inSettings = false }
                    )
                } else {
                    HomeScreen(
                        repository = app.settingsRepository,
                        agentController = app.agentController,
                        isOverlayShowing = isOverlayShowing,
                        onToggleFloatingBubble = { enable, jumpToDesktop ->
                            scope.launch {
                                app.settingsRepository.updateSettings {
                                    it.copy(floatingBubbleEnabled = enable)
                                }
                                if (enable && Settings.canDrawOverlays(this@MainActivity)) {
                                    AgentForegroundService.startOrUpdate(
                                        this@MainActivity,
                                        "Плавающий кружок активен на экране"
                                    )
                                    app.overlayController.showBubble(expandImmediately = false)
                                    if (jumpToDesktop) {
                                        val home = Intent(Intent.ACTION_MAIN).apply {
                                            addCategory(Intent.CATEGORY_HOME)
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        }
                                        runCatching { startActivity(home) }
                                    }
                                } else {
                                    app.overlayController.hideBubble()
                                    AgentForegroundService.updateIdleOrStop(this@MainActivity)
                                }
                            }
                        },
                        onOpenSettings = { openAdd ->
                            openAddProviderOnSettings = openAdd
                            inSettings = true
                        },
                        onRequestMicPermissionIfNeeded = {
                            val hasMic = ContextCompat.checkSelfPermission(
                                this@MainActivity,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasMic) {
                                requestRuntimePerms()
                                false
                            } else {
                                true
                            }
                        }
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val app = application as DotsApplication
        app.overlayController.setMainAppForeground(true)
    }

    override fun onResume() {
        super.onResume()
        val app = application as DotsApplication
        app.overlayController.setMainAppForeground(true)
    }

    override fun onStop() {
        super.onStop()
        // When user exits to One UI / OxygenOS desktop or game while a task is running or bubble is enabled,
        // ensure floating circle / working pill is shown on screen if overlay permission is granted.
        val app = application as DotsApplication
        app.overlayController.setMainAppForeground(false)
        val shouldFloat = app.settingsRepository.settings.value.floatingBubbleEnabled ||
            app.agentController.uiState.value.runState.isBusy
        if (shouldFloat && Settings.canDrawOverlays(this)) {
            app.overlayController.showBubble(expandImmediately = false)
        }
    }

    override fun onDestroy() {
        val app = application as DotsApplication
        app.agentController.onMinimizeMainAppForExecution = null
        super.onDestroy()
    }
}
