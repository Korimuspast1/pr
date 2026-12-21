package androidx.camera.core

class Preview {
    fun setSurfaceProvider(provider: Any?) {}
    companion object {
        fun Builder(): Builder = Builder()
    }
    class Builder {
        fun build(): Preview = Preview()
    }
}

class ImageAnalysis {
    fun setAnalyzer(executor: java.util.concurrent.Executor, analyzer: Analyzer) {}
    companion object {
        const val STRATEGY_KEEP_ONLY_LATEST: Int = 1
        fun Builder(): Builder = Builder()
    }
    class Builder {
        fun setBackpressureStrategy(strategy: Int): Builder = this
        fun build(): ImageAnalysis = ImageAnalysis()
    }
    fun interface Analyzer {
        fun analyze(image: ImageProxy)
    }
}

class ImageProxy {
    val image: android.media.Image? = null
    val imageInfo: ImageInfo = ImageInfo()
    fun close() {}
}

class ImageInfo {
    val rotationDegrees: Int = 0
}

class CameraSelector {
    companion object {
        val DEFAULT_BACK_CAMERA: CameraSelector = CameraSelector()
    }
}
