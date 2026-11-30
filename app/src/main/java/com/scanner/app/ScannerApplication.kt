package com.scanner.app

import android.app.Application
import com.scanner.app.nativebridge.NativeScanner

/**
 * Loads the native library eagerly so the first scan screen never blocks on
 * `System.loadLibrary`, and reports the native core version in logcat for
 * support tickets.
 */
class ScannerApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        runCatching {
            val version = NativeScanner.nativeVersion()
            android.util.Log.i("ScannerApp", "native core $version")
        }.onFailure {
            android.util.Log.e("ScannerApp", "native library failed to load", it)
        }
    }
}
