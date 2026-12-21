package androidx.compose.ui.graphics

// Top-level extension form so `import androidx.compose.ui.graphics.toArgb` resolves
// (the real Compose API exposes toArgb both as a member and an importable extension).
fun Color.toArgb(): Int = 0
