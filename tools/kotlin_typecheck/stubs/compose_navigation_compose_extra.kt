package androidx.navigation.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.currentBackStackEntry

@Composable
fun NavHostController.currentBackStackEntryAsState(): State<NavBackStackEntry?> =
    mutableStateOf(currentBackStackEntry())
