package androidx.compose.ui.draw

import androidx.compose.foundation.shape.Shape
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

fun Modifier.blur(radius: Dp, edgeTreatment: androidx.compose.ui.draw.BlurredEdgeTreatment = BlurredEdgeTreatment.Rectangle): Modifier = this

class BlurredEdgeTreatment {
    companion object {
        val Rectangle: BlurredEdgeTreatment = BlurredEdgeTreatment()
        val Unbounded: BlurredEdgeTreatment = BlurredEdgeTreatment()
    }
}

fun Modifier.rotate(degrees: Float): Modifier = this
fun Modifier.scale(scaleX: Float = 1f, scaleY: Float = 1f): Modifier = this
fun Modifier.alpha(alpha: Float): Modifier = this

fun Modifier.shadow(
    elevation: Dp,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(0.dp),
    clip: Boolean = elevation > 0.dp,
    ambientColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Black,
    spotColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Black,
): Modifier = this
