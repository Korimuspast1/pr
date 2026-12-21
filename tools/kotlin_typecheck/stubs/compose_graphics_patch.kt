package androidx.compose.ui.graphics

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize

class TileMode {
    companion object {
        val Clamp: TileMode = TileMode()
        val Repeat: TileMode = TileMode()
        val Mirror: TileMode = TileMode()
    }
}

class ImageBitmap {
    companion object {
        fun createFromBitmap(bitmap: android.graphics.Bitmap): ImageBitmap = ImageBitmap()
    }
}

fun android.graphics.Bitmap.asImageBitmap(): ImageBitmap = ImageBitmap()

class ColorFilter
open class Painter {
    fun DrawScope.draw(size: Size) {}
}
// ContentScale
class ContentScale {
    companion object {
        val Fit: ContentScale = ContentScale()
        val FillBounds: ContentScale = ContentScale()
        val Crop: ContentScale = ContentScale()
        val Inside: ContentScale = ContentScale()
    }
}

// ShaderBrush / ImageShader not needed
