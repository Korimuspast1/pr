package androidx.navigation

open class NavHostController {
    fun navigate(route: String) {}
    fun navigate(route: String, builder: NavOptionsBuilder.() -> Unit) {}
    fun navigate(route: String, navOptions: NavOptions) {}
    fun popBackStack(): Boolean = true
    fun popBackStack(route: String, inclusive: Boolean): Boolean = true
    fun getBackStackEntry(route: String): NavBackStackEntry = NavBackStackEntry()
}

class NavOptions
class NavOptionsBuilder {
    var launchSingleTop: Boolean = false
    var restoreState: Boolean = false
    fun popUpTo(route: String, builder: PopUpToBuilder.() -> Unit = {}) {}
    fun popUpTo(route: String) {}
}

class PopUpToBuilder {
    var inclusive: Boolean = false
    var saveState: Boolean = false
}

class NavType<T> {
    companion object {
        @JvmStatic val StringType: NavType<String> = NavType()
        @JvmStatic val IntType: NavType<Int> = NavType()
        @JvmStatic val BoolType: NavType<Boolean> = NavType()
    }
}

class NavArgument
fun navArgument(name: String, builder: NavArgumentBuilder.() -> Unit): NavArgument = NavArgument()
class NavArgumentBuilder {
    var type: NavType<*> = NavType.StringType
    var nullable: Boolean = false
    var defaultValue: Any? = null
}

class NavDestination(val route: String? = null)
class NavBackStackEntry {
    val arguments: android.os.Bundle? get() = android.os.Bundle()
    val destination: NavDestination get() = NavDestination()
}
