package androidx.compose.ui.text.style

class TextAlign {
    companion object {
        @JvmStatic val Left: TextAlign = TextAlign()
        @JvmStatic val Center: TextAlign = TextAlign()
        @JvmStatic val Right: TextAlign = TextAlign()
        @JvmStatic val Start: TextAlign = TextAlign()
        @JvmStatic val End: TextAlign = TextAlign()
    }
}

class TextOverflow {
    companion object {
        @JvmStatic val Clip: TextOverflow = TextOverflow()
        @JvmStatic val Ellipsis: TextOverflow = TextOverflow()
        @JvmStatic val Visible: TextOverflow = TextOverflow()
    }
}
