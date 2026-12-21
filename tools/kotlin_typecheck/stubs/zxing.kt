package com.google.zxing

enum class BarcodeFormat { QR_CODE, AZTEC, DATA_MATRIX, PDF_417, CODE_128, CODE_39 }

class MultiFormatWriter {
    fun encode(contents: String, format: BarcodeFormat, width: Int, height: Int): com.google.zxing.common.BitMatrix = com.google.zxing.common.BitMatrix()
}

class EncodeHintType
