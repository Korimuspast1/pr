package com.frament.numera.ui.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination
import androidx.navigation.NavType
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.frament.numera.ui.auth.AuthViewModel
import com.frament.numera.ui.auth.LoginScreen
import com.frament.numera.ui.auth.RegisterScreen
import com.frament.numera.ui.feed.FeedScreen
import com.frament.numera.ui.listing.ListingDetailScreen
import com.frament.numera.ui.profile.ProfileScreen
import com.frament.numera.ui.sell.SellScreen
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val TABS = listOf(
    Tab(Routes.FEED, "Лента", Icons.Filled.Storefront),
    Tab(Routes.SELL, "Продать", Icons.Filled.AddCircle),
    Tab(Routes.PROFILE, "Профиль", Icons.Filled.Person),
)

/** Logged-out flow: login ↔ register. */
@Composable
fun AuthNavHost(authViewModel: AuthViewModel, modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.LOGIN, modifier = modifier) {
        composable(Routes.LOGIN) {
            LoginScreen(authViewModel = authViewModel, onOpenRegister = { navController.navigate(Routes.REGISTER) })
        }
        composable(Routes.REGISTER) {
            RegisterScreen(
                authViewModel = authViewModel,
                onBack = { navController.popBackStack() },
            )
        }
    }
}

/** Logged-in flow: three bottom tabs plus the listing detail page. */
@Composable
fun MainNavHost(
    authViewModel: AuthViewModel,
    user: FirebaseUser,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination: NavDestination? = backStackEntry?.destination

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 0.dp,
            ) {
                TABS.forEach { tab ->
                    val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navController.navigateTab(tab.route) },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                            selectedIconColor = MaterialTheme.colorScheme.primary,
                            selectedTextColor = MaterialTheme.colorScheme.primary,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Routes.FEED,
            modifier = Modifier.padding(innerPadding),
        ) {
            composable(Routes.FEED) {
                FeedScreen(
                    onOpenListing = { id -> navController.navigate(Routes.listing(id)) },
                    onSellClick = { navController.navigateTab(Routes.SELL) },
                )
            }
            composable(Routes.SELL) {
                SellScreen(
                    onPublished = {
                        navController.navigateTab(Routes.FEED)
                        scope.launch { snackbarHostState.showSnackbar("Номер появился в ленте") }
                    },
                )
            }
            composable(Routes.PROFILE) {
                ProfileScreen(
                    uid = user.uid,
                    authViewModel = authViewModel,
                    onOpenListing = { id -> navController.navigate(Routes.listing(id)) },
                )
            }
            composable(
                route = Routes.LISTING,
                arguments = listOf(navArgument("id") { type = NavType.StringType }),
            ) { entry ->
                val id = entry.arguments?.getString("id").orEmpty()
                if (id.isNotEmpty()) {
                    ListingDetailScreen(
                        listingId = id,
                        currentUid = user.uid,
                        onBack = { navController.popBackStack() },
                        onDeleted = { navController.popBackStack() },
                    )
                }
            }
        }
    }
}
