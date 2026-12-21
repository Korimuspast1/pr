package com.vpnbox.client.core

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Locates and runs the bundled sing-box core.
 *
 * CI (`.github/workflows/vpn.yml`) downloads the official
 * SagerNet/sing-box Android binaries, renames the `sing-box` executable to
 * `libsingbox.so`, and drops it into `vpn/src/main/jniLibs/<abi>/` so it is
 * packaged into the APK under `lib/<abi>/`. The binary is never committed
 * to git (*.so is ignored).
 *
 * Because the package manager does not always preserve the execute bit on
 * extracted native libs, [execFile] copies the binary into the app's
 * private files dir and `chmod 0755` before returning it — guaranteeing a
 * runnable, writable-at-runtime process image.
 */
object CoreManager {

    const val CORE_NAME = "libsingbox.so"
    const val FALLBACK_NAME = "sing-box"

    fun abi(): String = Build.SUPPORTED_ABIS.firstOrNull() ?: "arm64-v8a"

    /** A guaranteed-executable sing-box binary in the app's private storage. */
    fun execFile(context: Context): File? {
        val files = File(context.filesDir, FALLBACK_NAME)
        val native = File(context.applicationInfo.nativeLibraryDir, CORE_NAME)
        return when {
            native.exists() && native.length() > 0 -> {
                runCatching {
                    native.inputStream().use { input ->
                        files.outputStream().use { out -> input.copyTo(out) }
                    }
                    files.setExecutable(true, false)
                }
                if (files.exists() && files.length() > 0) files else null
            }
            files.exists() && files.length() > 0 -> {
                files.setExecutable(true, false); files
            }
            else -> runCatching {
                val assetPath = "singbox/${abi()}/$FALLBACK_NAME"
                context.assets.open(assetPath).use { input ->
                    files.outputStream().use { out -> input.copyTo(out) }
                }
                files.setExecutable(true, false)
                files
            }.getOrNull()
        }
    }

    fun isAvailable(context: Context): Boolean = execFile(context) != null

    fun version(context: Context): String {
        val core = execFile(context) ?: return "core not bundled"
        return runCatching {
            val proc = ProcessBuilder(core.absolutePath, "version")
                .redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            out.lineSequence().firstOrNull()?.trim() ?: "unknown"
        }.getOrDefault("unknown")
    }

    /** Validate a config with `sing-box check -c <file>` (used before start). */
    fun checkConfig(context: Context, configFile: File): Result<String> {
        val core = execFile(context) ?: return Result.failure(IllegalStateException("sing-box core not found"))
        return runCatching {
            val proc = ProcessBuilder(core.absolutePath, "check", "-c", configFile.absolutePath)
                .redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0) throw IllegalStateException("sing-box check failed ($code): $out")
            out
        }
    }
}
