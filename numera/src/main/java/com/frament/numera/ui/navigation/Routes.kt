package com.frament.numera.ui.navigation

import androidx.navigation.NavHostController

/** Route names. `listing/{id}` takes the Firestore document id. */
object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val FEED = "feed"
    const val SELL = "sell"
    const val PROFILE = "profile"
    const val LISTING = "listing/{id}"

    fun listing(id: String): String = "listing/$id"
}

/**
 * Bottom-bar style navigation: keep one instance of the target, save/restore the
 * state of the other tabs, and never stack the same screen twice.
 */
fun NavHostController.navigateTab(route: String) {
    navigate(route) {
        popUpTo(Routes.FEED) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
