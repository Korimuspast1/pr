package androidx.compose.foundation.gestures

import androidx.compose.ui.geometry.Offset

class PointerInputChange { fun consume() {} }

fun detectTapGestures(onTap: ((Offset) -> Unit)? = null) {}
fun detectDragGestures(
    onDragStart: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    onDragCancel: (() -> Unit)? = null,
    onDrag: (PointerInputChange, Offset) -> Unit,
) {}
fun detectTransformGestures(onGesture: (centroid: Offset, pan: Offset, zoom: Float, rotation: Float) -> Unit) {}
