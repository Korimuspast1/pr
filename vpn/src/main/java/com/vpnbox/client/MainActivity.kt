package com.vpnbox.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vpnbox.client.ui.theme.VpnBoxTheme
import com.vpnbox.client.ui.home.HomeScreen
import com.vpnbox.client.ui.importui.ImportScreen
import com.vpnbox.client.ui.editor.EditorScreen
import com.vpnbox.client.ui.subscriptions.SubscriptionsScreen
import com.vpnbox.client.ui.routing.RoutingScreen
import com.vpnbox.client.ui.settings.SettingsScreen
import com.vpnbox.client.ui.logs.LogsScreen
import com.vpnbox.client.ui.qr.QrScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            VpnBoxTheme(useDarkTheme = true) {
                AppNavHost()
            }
        }
    }
}

@Composable
fun AppNavHost() {
    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = "home") {
        composable("home") { HomeScreen(nav) }
        composable("import") { ImportScreen(nav) }
        composable("subscriptions") { SubscriptionsScreen(nav) }
        composable("routing") { RoutingScreen(nav) }
        composable("settings") { SettingsScreen(nav) }
        composable("logs") { LogsScreen(nav) }
        composable(
            "qr?serverId={serverId}",
            arguments = listOf(navArgument("serverId") { type = NavType.StringType; nullable = true; defaultValue = null })
        ) { back ->
            QrScreen(nav, back.arguments?.getString("serverId"))
        }
        composable(
            "editor?serverId={serverId}",
            arguments = listOf(navArgument("serverId") { type = NavType.StringType; nullable = true; defaultValue = null })
        ) { back ->
            EditorScreen(nav, back.arguments?.getString("serverId"))
        }
    }
}
