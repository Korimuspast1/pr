package com.google.zxing.common

class BitMatrix {
    val width: Int get() = 0
    val height: Int get() = 0
    operator fun get(x: Int, y: Int): Boolean = false
}
