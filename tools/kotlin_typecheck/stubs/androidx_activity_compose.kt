package androidx.activity.compose

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable

@Composable
fun ComponentActivity.setContent(content: Function0<Unit>) {}

@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {}

@Composable
fun <I, O> rememberLauncherForActivityResult(
    contract: androidx.activity.result.contract.ActivityResultContract<I, O>,
    onResult: (O) -> Unit,
): androidx.activity.result.ActivityResultLauncher<I> = androidx.activity.result.ActivityResultLauncher()

/*
 * NOTE: registerForActivityResult is a *member* of ComponentActivity
 * (androidx.activity.ActivityResultCaller), declared in androidx_activity.kt.
 * Declaring it here as an extension turns every call inside an Activity into a
 * false positive.
 */
