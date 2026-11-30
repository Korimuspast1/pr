package androidx.activity

/**
 * `registerForActivityResult` is a **member** of ComponentActivity (it lives in
 * androidx.activity's `ActivityResultCaller`), not an import from
 * androidx.activity.result. Putting it on the class mirrors the real API.
 */
open class ComponentActivity : android.app.Activity(), ActivityResultCaller {
    override fun <I, O> registerForActivityResult(
        contract: androidx.activity.result.contract.ActivityResultContract<I, O>,
        callback: (O) -> Unit,
    ): androidx.activity.result.ActivityResultLauncher<I> = androidx.activity.result.ActivityResultLauncher()
}

interface ActivityResultCaller {
    fun <I, O> registerForActivityResult(
        contract: androidx.activity.result.contract.ActivityResultContract<I, O>,
        callback: (O) -> Unit,
    ): androidx.activity.result.ActivityResultLauncher<I>
}

fun ComponentActivity.enableEdgeToEdge() {}
