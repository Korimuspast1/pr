package androidx.lifecycle.viewmodel.compose

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel

/* viewModel(key = ...) { factory } — used by ListingDetailScreen. */
@Composable
inline fun <reified VM : ViewModel> viewModel(
    key: String? = null,
    noinline factory: () -> VM,
): VM = factory()
