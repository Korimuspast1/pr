package androidx.navigation

/* NavDestination + hierarchy. The compose-side currentBackStackEntryAsState
 * lives in compose_navigation_compose_extra.kt (package androidx.navigation.compose). */

open class NavDestination {
    val route: String? get() = null
    val id: Int get() = 0
    val parent: NavGraph? get() = null
    val hierarchy: Sequence<NavDestination> get() = emptySequence()
    val arguments: List<NavArgument> get() = emptyList()
    val deepLinks: List<Any> get() = emptyList()
    val displayName: String? get() = null

    companion object {
        val NavDestination.hierarchy: Sequence<NavDestination> get() = emptySequence()
    }
}

class NavGraph : NavDestination() {
    val startDestinationId: Int get() = 0
    val nodes: List<NavDestination> get() = emptyList()
    fun findNode(route: String): NavDestination? = null
}

fun NavHostController.currentBackStackEntry(): NavBackStackEntry? = null
