package androidx.navigation

open class NavHostController {
    fun navigate(route: String) {}
    fun navigate(route: String, builder: NavOptionsBuilder.() -> Unit) {}
    fun popBackStack(): Boolean = true
}

class NavOptionsBuilder {
    fun popUpTo(route: String) {}
    fun popUpTo(route: String, builder: PopUpToBuilder.() -> Unit) {}
}

class PopUpToBuilder { var inclusive: Boolean = false }

class NavType<T> {
    companion object { @JvmStatic val StringType: NavType<String> = NavType() }
}

class NavArgument
fun navArgument(name: String, builder: NavArgumentBuilder.() -> Unit): NavArgument = NavArgument()
class NavArgumentBuilder { var type: NavType<*> = NavType.StringType }

class NavBackStackEntry { val arguments: android.os.Bundle? get() = android.os.Bundle() }
fun android.os.Bundle.getString(key: String): String? = null
