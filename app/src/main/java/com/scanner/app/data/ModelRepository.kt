package com.scanner.app.data

import android.content.Context
import java.io.File

/**
 * Loads finished models for the viewer. GLB is parsed by the renderer
 * (renderer/GlbLoader.kt); this repository only resolves paths and caches the
 * small metadata the gallery and viewer need.
 */
class ModelRepository(private val context: Context) {

    data class ModelHandle(
        val scanId: String,
        val glb: File?,
        val obj: File?,
        val ply: File?,
        val thumbnail: File?,
        val texture: File?,
    )

    fun resolve(scan: ScanEntity): ModelHandle {
        val dir = File(scan.exportDir)
        fun pick(vararg names: String): File? {
            names.forEach { name ->
                val f = File(dir, name)
                if (f.exists() && f.length() > 0) return f
            }
            val byExt = dir.listFiles()?.firstOrNull { file ->
                names.any { it.endsWith(file.extension, ignoreCase = true) }
            }
            return byExt
        }
        return ModelHandle(
            scanId = scan.id,
            glb = scan.modelPath?.let(::File)?.takeIf { it.exists() } ?: pick("model.glb", ".glb"),
            obj = pick(".obj"),
            ply = pick(".ply"),
            thumbnail = scan.thumbnailPath?.let(::File)?.takeIf { it.exists() }
                ?: File(context.filesDir, "scans/${scan.id}/thumbnail.jpg").takeIf { it.exists() },
            texture = scan.texturePath?.let(::File)?.takeIf { it.exists() },
        )
    }
}
