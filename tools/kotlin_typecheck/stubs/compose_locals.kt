package androidx.compose.ui.platform

import androidx.compose.runtime.Composable
import androidx.lifecycle.LifecycleOwner

val LocalContext: android.content.Context @Composable get() = throw UnsupportedOperationException()
val LocalLifecycleOwner: LifecycleOwner @Composable get() = throw UnsupportedOperationException()
