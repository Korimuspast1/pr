package androidx.navigation.compose

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.navigation.NavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController

@Composable
fun rememberNavController(): NavHostController = NavHostController()

class NavGraphBuilder

fun NavGraphBuilder.composable(
    route: String,
    arguments: List<NavArgument> = emptyList(),
    enterTransition: (() -> EnterTransition)? = null,
    exitTransition: (() -> ExitTransition)? = null,
    popEnterTransition: (() -> EnterTransition)? = null,
    popExitTransition: (() -> ExitTransition)? = null,
    content: @Composable (NavBackStackEntry) -> Unit,
) {}

@Composable
fun NavHost(
    navController: NavHostController,
    startDestination: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier.INSTANCE,
    enterTransition: (() -> EnterTransition)? = null,
    exitTransition: (() -> ExitTransition)? = null,
    popEnterTransition: (() -> EnterTransition)? = null,
    popExitTransition: (() -> ExitTransition)? = null,
    builder: NavGraphBuilder.() -> Unit,
) {}
