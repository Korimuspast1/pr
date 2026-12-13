package com.scanner.app.ui.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.scanner.app.ScannerApplication
import com.scanner.app.security.LicensingConfig
import com.scanner.app.security.LicensingManager
import com.scanner.app.ui.license.LicenseScreen
import com.scanner.app.ui.license.LicenseSplash
import com.scanner.app.ui.gallery.GalleryScreen
import com.scanner.app.ui.gallery.GalleryViewModel
import com.scanner.app.ui.scan.ScanScreen
import com.scanner.app.ui.settings.SettingsScreen
import com.scanner.app.ui.viewer.ViewerScreen
import kotlinx.coroutines.launch

/** Route table for the four screens plus the licence gate. */
object Routes {
    const val LICENCE = "licence"
    const val GALLERY = "gallery"
    const val SCAN = "scan"
    const val VIEWER = "viewer/{scanId}"
    const val SETTINGS = "settings"

    fun viewer(scanId: String) = "viewer/$scanId"
}

@Composable
fun ScannerNavHost(navController: NavHostController = rememberNavController()) {
    val context = LocalContext.current
    val licensing = (context.applicationContext as ScannerApplication).licensing
    val licence by licensing.state.collectAsStateWithLifecycle()

    // First check runs once per process; afterwards the scanner screens are
    // only reachable when the guard says the licence is good.
    LaunchedEffect(Unit) {
        if (!licence.checked) {
            licensing.refresh(LicensingConfig.SERVER_BASE_URL)
            if (!licensing.state.value.licensed) licensing.evaluateOfflineLease()
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.LICENCE,
        enterTransition = { fadeIn(tween(220)) },
        exitTransition = { fadeOut(tween(160)) },
        popEnterTransition = { fadeIn(tween(220)) },
        popExitTransition = { fadeOut(tween(160)) },
    ) {
        composable(Routes.LICENCE) {
            LicenseGate(
                licensing = licensing,
                onUnlocked = {
                    navController.navigate(Routes.GALLERY) {
                        popUpTo(Routes.LICENCE) { inclusive = true }
                    }
                },
            )
        }

        composable(Routes.GALLERY) {
            val galleryViewModel: GalleryViewModel = viewModel()
            GalleryScreen(
                onOpenScan = { scanId -> navController.navigate(Routes.viewer(scanId)) },
                onStartScan = {
                    // Defence in depth: even if this screen were patched open,
                    // scanner_native refuses createSession without the latch.
                    if (licensing.state.value.licensed) navController.navigate(Routes.SCAN)
                },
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

@Composable
private fun LicenseGate(licensing: LicensingManager, onUnlocked: () -> Unit) {
    val state by licensing.state.collectAsStateWithLifecycle()
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(state.licensed) {
        if (state.licensed) onUnlocked()
    }

    when {
        !state.checked -> LicenseSplash()
        else -> LicenseScreen(
            state = state,
            onActivateToken = { token -> scope.launch { licensing.activateWithToken(token) } },
            onActivateAccount = { identity, password ->
                scope.launch {
                    licensing.activateWithAccount(identity, password, LicensingConfig.SERVER_BASE_URL)
                }
            },
            onRetry = {
                scope.launch {
                    licensing.refresh(LicensingConfig.SERVER_BASE_URL)
                    if (!licensing.state.value.licensed) licensing.evaluateOfflineLease()
                }
            },
            onContinueOffline = { licensing.evaluateOfflineLease() },
        )
    }
}
