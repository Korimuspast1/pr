package androidx.compose.ui.platform

import androidx.compose.runtime.CompositionLocal
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.SoftwareKeyboardController

/* LocalFocusManager / LocalSoftwareKeyboardController are CompositionLocals. */
val LocalFocusManager: CompositionLocal<FocusManager> = CompositionLocal()
val LocalSoftwareKeyboardController: CompositionLocal<SoftwareKeyboardController?> = CompositionLocal()
