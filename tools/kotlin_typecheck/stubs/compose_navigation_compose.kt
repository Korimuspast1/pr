package androidx.navigation.compose

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.navigation.NavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController

@Composable
fun rememberNavController(): NavHostController = NavHostController()

class NavGraphBuilder {
    fun composable(
        route: String,
        arguments: List<NavArgument> = emptyList(),
        enterTransition: (() -> EnterTransition)? = null,
        exitTransition: (() -> ExitTransition)? = null,
        popEnterTransition: (() -> EnterTransition)? = null,
        popExitTransition: (() -> ExitTransition)? = null,
        content: Function1<NavBackStackEntry, Unit>,
    ) {}
}

fun NavGraphBuilder.composable(
    route: String,
    arguments: List<NavArgument> = emptyList(),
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
