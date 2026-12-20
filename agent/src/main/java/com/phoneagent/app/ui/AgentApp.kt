package com.phoneagent.app.ui

import android.app.Application
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.phoneagent.app.ui.chat.ChatScreen
import com.phoneagent.app.ui.chat.ChatViewModel
import com.phoneagent.app.ui.files.FilesScreen
import com.phoneagent.app.ui.files.FilesViewModel
import com.phoneagent.app.ui.settings.SettingsScreen
import com.phoneagent.app.ui.settings.SettingsViewModel

private data class Tab(val route: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val Tabs = listOf(
    Tab("chat", "Чат", Icons.AutoMirrored.Filled.Chat),
    Tab("files", "Файлы", Icons.Filled.Folder),
    Tab("settings", "Настройки", Icons.Filled.Settings),
)

@Composable
fun AgentApp() {
    val navController = rememberNavController()
    val context = LocalContext.current
    val app = context.applicationContext as Application

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tabs.forEach { tab ->
                    NavigationBarItem(
                        selected = navController.currentDestination?.route == tab.route,
                        onClick = {
                            navController.navigate(tab.route) {
                                popUpTo(navController.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(
            navController = navController,
            startDestination = "chat",
            modifier = Modifier.padding(padding),
        ) {
            composable("chat") {
                val vm: ChatViewModel = viewModel { ChatViewModel(app) }
                ChatScreen(
                    viewModel = vm,
                    onOpenFiles = { navController.navigate("files") },
                    onOpenSettings = { navController.navigate("settings") },
                )
            }
            composable("files") {
                val vm: FilesViewModel = viewModel { FilesViewModel(app) }
                FilesScreen(viewModel = vm, onBack = { navController.popBackStack() })
            }
            composable("settings") {
                val vm: SettingsViewModel = viewModel { SettingsViewModel(app) }
                SettingsScreen(viewModel = vm, onBack = { navController.popBackStack() })
            }
        }
    }
}
