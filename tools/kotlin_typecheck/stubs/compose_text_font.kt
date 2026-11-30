package androidx.compose.ui.text.font

class FontFamily {
    companion object {
        @JvmStatic val SansSerif: FontFamily = FontFamily()
        @JvmStatic val Serif: FontFamily = FontFamily()
        @JvmStatic val Monospace: FontFamily = FontFamily()
        @JvmStatic val Default: FontFamily = FontFamily()
    }
}

@JvmInline value class FontWeight(val weight: Int) {
    companion object {
        @JvmStatic val Thin: FontWeight = FontWeight(100)
        @JvmStatic val Light: FontWeight = FontWeight(300)
        @JvmStatic val Normal: FontWeight = FontWeight(400)
        @JvmStatic val Medium: FontWeight = FontWeight(500)
        @JvmStatic val SemiBold: FontWeight = FontWeight(600)
        @JvmStatic val Bold: FontWeight = FontWeight(700)
        @JvmStatic val ExtraBold: FontWeight = FontWeight(800)
        @JvmStatic val Black: FontWeight = FontWeight(900)
    }
}

class FontStyle
