package com.scanner.app.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.scanner.app.ui.gallery.GalleryScreen
import com.scanner.app.ui.gallery.GalleryViewModel
import com.scanner.app.ui.scan.ScanScreen
import com.scanner.app.ui.settings.SettingsScreen
import com.scanner.app.ui.viewer.ViewerScreen

/** Route table for the four screens. */
object Routes {
    const val GALLERY = "gallery"
    const val SCAN = "scan"
    const val VIEWER = "viewer/{scanId}"
    const val SETTINGS = "settings"

    fun viewer(scanId: String) = "viewer/$scanId"
}

@Composable
fun ScannerNavHost(navController: NavHostController = rememberNavController()) {
    NavHost(
        navController = navController,
        startDestination = Routes.GALLERY,
        enterTransition = { fadeIn(tween(220)) },
        exitTransition = { fadeOut(tween(160)) },
        popEnterTransition = { fadeIn(tween(220)) },
        popExitTransition = { fadeOut(tween(160)) },
    ) {
        composable(Routes.GALLERY) {
            val galleryViewModel: GalleryViewModel = viewModel()
            GalleryScreen(
                onOpenScan = { scanId -> navController.navigate(Routes.viewer(scanId)) },
                onStartScan = { navController.navigate(Routes.SCAN) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
                viewModel = galleryViewModel,
            )
        }

        composable(Routes.SCAN) {
            ScanScreen(
                onBack = { navController.popBackStack() },
                onFinished = { scanId ->
                    navController.navigate(Routes.viewer(scanId)) {
                        popUpTo(Routes.GALLERY)
                    }
                },
            )
        }

        composable(
            route = Routes.VIEWER,
            arguments = listOf(navArgument("scanId") { type = NavType.StringType }),
        ) { entry ->
            val scanId = entry.arguments?.getString("scanId").orEmpty()
            ViewerScreen(scanId = scanId, onBack = { navController.popBackStack() })
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
    }
}
