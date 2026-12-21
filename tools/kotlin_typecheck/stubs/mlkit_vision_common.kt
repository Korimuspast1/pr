package com.google.mlkit.vision.common

import android.media.Image

class InputImage {
    companion object {
        fun fromMediaImage(image: Image, rotation: Int): InputImage = InputImage()
        fun fromBitmap(bitmap: android.graphics.Bitmap): InputImage = InputImage()
    }
    fun getBitmap(): android.graphics.Bitmap? = null
}
