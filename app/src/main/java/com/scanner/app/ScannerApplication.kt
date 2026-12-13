package com.scanner.app

import android.app.Application
import com.scanner.app.nativebridge.NativeScanner
import com.scanner.app.security.LicensingManager

/**
 * Loads the native libraries eagerly so the first screen never blocks on
 * `System.loadLibrary`, and owns the single [LicensingManager] for the process.
 *
 * The guard is loaded *before* the scanner core on purpose: scanner_native
 * links against libscanner_guard.so, and its session entry points refuse to
 * run while the native licence latch is down.
 */
class ScannerApplication : Application() {

    lateinit var licensing: LicensingManager
        private set

    override fun onCreate() {
        super.onCreate()
        licensing = LicensingManager(this)
        runCatching {
            val version = NativeScanner.nativeVersion()
            android.util.Log.i("ScannerApp", "native core $version")
        }.onFailure {
            android.util.Log.e("ScannerApp", "native library failed to load", it)
        }
    }
}
