package com.google.mlkit.vision.barcode

import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage

object BarcodeScanning {
    fun getClient(): BarcodeScanner = BarcodeScanner()
}

class BarcodeScanner {
    fun process(image: InputImage): Task<List<Barcode>> = Task()
}
