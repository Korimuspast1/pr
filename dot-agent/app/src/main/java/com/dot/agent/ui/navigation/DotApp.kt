package com.dot.agent.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.dot.agent.ui.agent.AgentScreen
import com.dot.agent.ui.chat.ChatScreen
import com.dot.agent.ui.home.HomeScreen
import com.dot.agent.ui.settings.SettingsScreen

object Routes {
    const val HOME = "home"
    const val CHAT = "chat"
    const val AGENT = "agent"
    const val SETTINGS = "settings"
}

@Composable
fun DotApp(startRoute: String) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = startRoute) {
        composable(Routes.HOME) {
            HomeScreen(
                onOpenChat = { navController.navigate(Routes.CHAT) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                onOpenAgent = { navController.navigate(Routes.AGENT) },
            )
        }
        composable(Routes.CHAT) {
            ChatScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.AGENT) {
            AgentScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}