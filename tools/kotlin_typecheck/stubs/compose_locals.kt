package androidx.compose.ui.platform

import androidx.compose.runtime.Composable
import androidx.lifecycle.LifecycleOwner

class ProvidableCompositionLocal<T>(private val value: T) {
    val current: T get() = value
}

val LocalContext: ProvidableCompositionLocal<android.content.Context> @Composable get() =
    ProvidableCompositionLocal(android.content.Context())
val LocalLifecycleOwner: LifecycleOwner @Composable get() = throw UnsupportedOperationException()
