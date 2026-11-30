package com.scanner.app.renderer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.scanner.app.domain.MeshGeometry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal GLB (glTF 2.0 binary) reader for files produced by the native
 * exporter (`gltf_writer.cpp`).
 *
 * Supported
 *  * single/multi primitive meshes with POSITION / NORMAL / TEXCOORD_0,
 *  * 8/16/32-bit indices, interleaved bufferViews (byteStride honoured),
 *  * node transforms (matrix or TRS) and nested node hierarchy,
 *  * embedded PNG/JPEG textures (single atlas, index 0).
 *
 * Explicitly unsupported (never emitted by the exporter): skinning, animation,
 * Draco compression, sparse accessors, morph targets.
 *
 * The result is a [MeshGeometry] ready for [ModelViewerRenderer] plus the albedo
 * [Bitmap] used by the textured view mode and the raw UV set used by the
 * measurement overlay.
 */
object GlbLoader {

    private const val TAG = "GlbLoader"
    private const val MAGIC = 0x46546C67 // "glTF"
    private const val CHUNK_JSON = 0x4E4F534A
    private const val CHUNK_BIN = 0x004E4942

    const val COMPONENT_BYTE = 5120
    const val COMPONENT_UNSIGNED_BYTE = 5121
    const val COMPONENT_SHORT = 5122
    const val COMPONENT_UNSIGNED_SHORT = 5123
    const val COMPONENT_UNSIGNED_INT = 5125
    const val COMPONENT_FLOAT = 5126

    data class LoadedModel(
        val mesh: MeshGeometry,
        val texture: Bitmap?,
        val name: String,
        val textureCoordinates: FloatArray,
    ) {
        val triangleCount: Int get() = mesh.triangleCount
        val vertexCount: Int get() = mesh.vertexCount
    }

    fun load(file: File): LoadedModel? {
        if (!file.exists() || file.length() < 20) {
            Log.w(TAG, "missing or truncated GLB: ${file.absolutePath}")
            return null
        }
        return try {
            parse(file.readBytes())
        } catch (e: Exception) {
            Log.e(TAG, "failed to parse ${file.name}", e)
            null
        }
    }

    fun parse(bytes: ByteArray): LoadedModel? {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 12 || buffer.int != MAGIC) return null
        val version = buffer.int
        if (version != 2) {
            Log.w(TAG, "unsupported glTF version $version")
            return null
        }
        val declaredLength = buffer.int
        if (declaredLength > bytes.size) return null

        var json: String? = null
        var binary: ByteBuffer? = null
        while (buffer.remaining() >= 8) {
            val chunkLength = buffer.int
            val chunkType = buffer.int
            if (chunkLength < 0 || chunkLength > buffer.remaining()) break
            val chunk = ByteArray(chunkLength)
            buffer.get(chunk)
            when (chunkType) {
                CHUNK_JSON -> json = String(chunk, Charsets.UTF_8).trim('\u0000', ' ', '\n')
                CHUNK_BIN -> binary = ByteBuffer.wrap(chunk).order(ByteOrder.LITTLE_ENDIAN)
                else -> Unit
            }
        }
        val jsonText = json ?: return null
        val document = MiniJson.parse(jsonText) as? Map<*, *> ?: return null
        return GltfReader(document, binary).build()
    }

    // ---------------------------------------------------------------- reader

    private class GltfReader(
        private val doc: Map<*, *>,
        private val bin: ByteBuffer?,
    ) {
        private val accessors = doc.list("accessors")
        private val views = doc.list("bufferViews")
        private val meshes = doc.list("meshes")
        private val nodes = doc.list("nodes")

        private val positions = ArrayList<Float>(1 shl 16)
        private val normals = ArrayList<Float>(1 shl 16)
        private val uvs = ArrayList<Float>(1 shl 16)
        private val indices = ArrayList<Int>(1 shl 17)

        fun build(): LoadedModel? {
            val scenes = doc.list("scenes")
            val sceneIndex = (doc["scene"] as? Number)?.toInt() ?: 0
            val scene = scenes.getOrNull(sceneIndex) as? Map<*, *>
            val roots: List<Int> = scene?.intList("nodes")?.takeIf { it.isNotEmpty() }
                ?: nodes.indices.toList()

            roots.forEach { visitNode(it, identity()) }
            if (positions.isEmpty() || indices.isEmpty()) {
                Log.w(TAG, "no geometry found in GLB")
                return null
            }
            val vertexCount = positions.size / 3
            val mesh = MeshGeometry(
                positions = positions.toFloatArray(),
                normals = normals.toFloatArray(),
                colors = FloatArray(vertexCount * 3) { 1f },
                indices = indices.toIntArray(),
            )
            // Trim UV list so a primitive without UVs cannot desync the array.
            val uvArray = if (uvs.size == vertexCount * 2) {
                uvs.toFloatArray()
            } else {
                FloatArray(vertexCount * 2)
            }
            return LoadedModel(
                mesh = mesh,
                texture = loadTexture(),
                name = (doc["asset"] as? Map<*, *>)?.get("generator") as? String ?: "scan",
                textureCoordinates = uvArray,
            )
        }

        private fun visitNode(index: Int, parent: FloatArray) {
            val node = nodes.getOrNull(index) as? Map<*, *> ?: return
            val transform = multiply(parent, nodeTransform(node))
            val meshIndex = (node["mesh"] as? Number)?.toInt()
            if (meshIndex != null) {
                val mesh = meshes.getOrNull(meshIndex) as? Map<*, *>
                mesh?.list("primitives")?.forEach { appendPrimitive(it as? Map<*, *> ?: return@forEach, transform) }
            }
            node.intList("children").forEach { visitNode(it, transform) }
        }

        private fun appendPrimitive(primitive: Map<*, *>, transform: FloatArray) {
            val attributes = primitive["attributes"] as? Map<*, *> ?: return
            val positionAccessor = (attributes["POSITION"] as? Number)?.toInt() ?: return
            val position = readFloats(positionAccessor, 3) ?: return
            val normal = (attributes["NORMAL"] as? Number)?.toInt()?.let { readFloats(it, 3) }
            val uv = (attributes["TEXCOORD_0"] as? Number)?.toInt()?.let { readFloats(it, 2) }
            val indexAccessor = (primitive["indices"] as? Number)?.toInt()
            val localIndices = indexAccessor?.let { readIndices(it) }
                ?: IntArray(position.size / 3) { it }

            val baseVertex = positions.size / 3
            val normalTransform = upperLeft3x3(transform)
            var v = 0
            while (v < position.size) {
                val x = position[v]
                val y = position[v + 1]
                val z = position[v + 2]
                positions.add(transform[0] * x + transform[4] * y + transform[8] * z + transform[12])
                positions.add(transform[1] * x + transform[5] * y + transform[9] * z + transform[13])
                positions.add(transform[2] * x + transform[6] * y + transform[10] * z + transform[14])
                if (normal != null) {
                    val nx = normal[v]
                    val ny = normal[v + 1]
                    val nz = normal[v + 2]
                    val tx = normalTransform[0] * nx + normalTransform[3] * ny + normalTransform[6] * nz
                    val ty = normalTransform[1] * nx + normalTransform[4] * ny + normalTransform[7] * nz
                    val tz = normalTransform[2] * nx + normalTransform[5] * ny + normalTransform[8] * nz
                    val len = kotlin.math.sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
                    normals.add(tx / len)
                    normals.add(ty / len)
                    normals.add(tz / len)
                } else {
                    normals.add(0f); normals.add(1f); normals.add(0f)
                }
                v += 3
            }
            val localVertexCount = position.size / 3
            localIndices.forEach { indices.add(baseVertex + it) }
            if (uv != null && uv.size == localVertexCount * 2) {
                uv.forEach { uvs.add(it) }
            } else {
                repeat(localVertexCount) { uvs.add(0f); uvs.add(0f) }
            }
        }

        // ---------------------------------------------------- accessor reading

        private fun readFloats(accessorIndex: Int, components: Int): FloatArray? {
            val accessor = accessors.getOrNull(accessorIndex) as? Map<*, *> ?: return null
            val count = (accessor["count"] as? Number)?.toInt() ?: return null
            val componentType = (accessor["componentType"] as? Number)?.toInt() ?: COMPONENT_FLOAT
            val type = accessor["type"] as? String ?: return null
            if (typeComponents(type) != components) return null
            if (accessor["sparse"] != null) {
                Log.w(TAG, "sparse accessors unsupported; skipping")
                return null
            }
            val componentSize = componentSize(componentType)
            val stride = viewStride(accessor) ?: (componentSize * components)
            val start = accessorStart(accessor) ?: return null
            val source = bin ?: return null
            val required = start + (count - 1) * stride + componentSize * components
            if (count > 0 && required > source.capacity()) return null

            val out = FloatArray(count * components)
            for (i in 0 until count) {
                val base = start + i * stride
                for (c in 0 until components) {
                    val at = base + c * componentSize
                    out[i * components + c] = readComponent(source, at, componentType)
                }
            }
            return out
        }

        private fun readIndices(accessorIndex: Int): IntArray? {
            val accessor = accessors.getOrNull(accessorIndex) as? Map<*, *> ?: return null
            val count = (accessor["count"] as? Number)?.toInt() ?: return null
            val componentType = (accessor["componentType"] as? Number)?.toInt() ?: COMPONENT_UNSIGNED_SHORT
            val componentSize = componentSize(componentType)
            val stride = viewStride(accessor) ?: componentSize
            val start = accessorStart(accessor) ?: return null
            val source = bin ?: return null
            if (count > 0 && start + (count - 1) * stride + componentSize > source.capacity()) return null
            val out = IntArray(count)
            for (i in 0 until count) {
                out[i] = readComponent(source, start + i * stride, componentType).toInt()
            }
            return out
        }

        private fun readComponent(source: ByteBuffer, index: Int, componentType: Int): Float =
            when (componentType) {
                COMPONENT_FLOAT -> source.getFloat(index)
                COMPONENT_UNSIGNED_SHORT -> (source.getShort(index).toInt() and 0xFFFF).toFloat()
                COMPONENT_SHORT -> source.getShort(index).toFloat()
                COMPONENT_UNSIGNED_BYTE -> (source.get(index).toInt() and 0xFF).toFloat()
                COMPONENT_BYTE -> source.get(index).toFloat()
                COMPONENT_UNSIGNED_INT -> (source.getInt(index).toLong() and 0xFFFF_FFFFL).toFloat()
                else -> 0f
            }

        private fun accessorStart(accessor: Map<*, *>): Int? {
            val viewIndex = (accessor["bufferView"] as? Number)?.toInt() ?: return null
            val view = views.getOrNull(viewIndex) as? Map<*, *> ?: return null
            val viewOffset = (view["byteOffset"] as? Number)?.toInt() ?: 0
            val accessorOffset = (accessor["byteOffset"] as? Number)?.toInt() ?: 0
            return viewOffset + accessorOffset
        }

        private fun viewStride(accessor: Map<*, *>): Int? {
            val viewIndex = (accessor["bufferView"] as? Number)?.toInt() ?: return null
            val view = views.getOrNull(viewIndex) as? Map<*, *> ?: return null
            return (view["byteStride"] as? Number)?.toInt()
        }

        // -------------------------------------------------------------- texture

        private fun loadTexture(): Bitmap? {
            val images = doc.list("images")
            val textures = doc.list("textures")
            val texture = textures.firstOrNull() as? Map<*, *>
            val imageIndex = (texture?.get("source") as? Number)?.toInt() ?: 0
            val image = images.getOrNull(imageIndex) as? Map<*, *> ?: return null
            val viewIndex = (image["bufferView"] as? Number)?.toInt() ?: return null
            val view = views.getOrNull(viewIndex) as? Map<*, *> ?: return null
            val source = bin ?: return null
            val offset = (view["byteOffset"] as? Number)?.toInt() ?: 0
            val length = (view["byteLength"] as? Number)?.toInt() ?: return null
            if (offset < 0 || length <= 0 || offset + length > source.capacity()) return null
            val bytes = ByteArray(length)
            (source.duplicate() as ByteBuffer).apply {
                position(offset)
                get(bytes)
            }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }

        // ------------------------------------------------------------ transforms

        private fun nodeTransform(node: Map<*, *>): FloatArray {
            val matrix = node.floatList("matrix")
            if (matrix.size == 16) return matrix.toFloatArray()
            val translation = node.floatList("translation").let {
                if (it.size == 3) it else listOf(0f, 0f, 0f)
            }
            val rotation = node.floatList("rotation").let {
                if (it.size == 4) it else listOf(0f, 0f, 0f, 1f)
            }
            val scale = node.floatList("scale").let {
                if (it.size == 3) it else listOf(1f, 1f, 1f)
            }
            return compose(translation, rotation, scale)
        }

        private fun compose(t: List<Float>, r: List<Float>, s: List<Float>): FloatArray {
            val x = r[0]; val y = r[1]; val z = r[2]; val w = r[3]
            val xx = x * x; val yy = y * y; val zz = z * z
            val xy = x * y; val xz = x * z; val yz = y * z
            val wx = w * x; val wy = w * y; val wz = w * z
            return floatArrayOf(
                (1 - 2 * (yy + zz)) * s[0], (2 * (xy + wz)) * s[0], (2 * (xz - wy)) * s[0], 0f,
                (2 * (xy - wz)) * s[1], (1 - 2 * (xx + zz)) * s[1], (2 * (yz + wx)) * s[1], 0f,
                (2 * (xz + wy)) * s[2], (2 * (yz - wx)) * s[2], (1 - 2 * (xx + yy)) * s[2], 0f,
                t[0], t[1], t[2], 1f,
            )
        }

        private fun identity() = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )

        private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
            val out = FloatArray(16)
            for (col in 0 until 4) {
                for (row in 0 until 4) {
                    var sum = 0f
                    for (k in 0 until 4) sum += a[k * 4 + row] * b[col * 4 + k]
                    out[col * 4 + row] = sum
                }
            }
            return out
        }

        private fun upperLeft3x3(m: FloatArray) = floatArrayOf(
            m[0], m[1], m[2],
            m[4], m[5], m[6],
            m[8], m[9], m[10],
        )
    }

    // -------------------------------------------------------------- helpers

    private fun typeComponents(type: String): Int = when (type) {
        "SCALAR" -> 1
        "VEC2" -> 2
        "VEC3" -> 3
        "VEC4" -> 4
        "MAT2" -> 4
        "MAT3" -> 9
        "MAT4" -> 16
        else -> 0
    }

    private fun componentSize(componentType: Int): Int = when (componentType) {
        COMPONENT_BYTE, COMPONENT_UNSIGNED_BYTE -> 1
        COMPONENT_SHORT, COMPONENT_UNSIGNED_SHORT -> 2
        else -> 4
    }

    private fun Map<*, *>.list(key: String): List<Any?> =
        (this[key] as? List<*>)?.map { it } ?: emptyList()

    private fun Map<*, *>.intList(key: String): List<Int> =
        (this[key] as? List<*>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()

    private fun Map<*, *>.floatList(key: String): List<Float> =
        (this[key] as? List<*>)?.mapNotNull { (it as? Number)?.toFloat() } ?: emptyList()
}

/**
 * Tiny recursive-descent JSON parser for the glTF JSON chunk. Keeps the loader
 * free of `org.json` (which behaves differently under Robolectric/JVM tests).
 */
internal object MiniJson {

    fun parse(text: String): Any? {
        val parser = Parser(text)
        return parser.readValue()
    }

    private class Parser(private val text: String) {
        private var index = 0

        private fun skipWhitespace() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (index >= text.length) return null
            return when (val c = text[index]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> if (c == '-' || c.isDigit()) readNumber() else null
            }
        }

        private fun expect(literal: String) {
            require(text.startsWith(literal, index)) { "bad literal at $index" }
            index += literal.length
        }

        private fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            index++ // {
            skipWhitespace()
            if (index < text.length && text[index] == '}') { index++; return map }
            while (index < text.length) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                require(index < text.length && text[index] == ':') { "expected ':' at $index" }
                index++
                map[key] = readValue()
                skipWhitespace()
                if (index >= text.length) break
                when (text[index]) {
                    ',' -> index++
                    '}' -> { index++; return map }
                    else -> error("expected ',' or '}' at $index")
                }
            }
            return map
        }

        private fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            index++ // [
            skipWhitespace()
            if (index < text.length && text[index] == ']') { index++; return list }
            while (index < text.length) {
                list.add(readValue())
                skipWhitespace()
                if (index >= text.length) break
                when (text[index]) {
                    ',' -> index++
                    ']' -> { index++; return list }
                    else -> error("expected ',' or ']' at $index")
                }
            }
            return list
        }

        private fun readString(): String {
            skipWhitespace()
            require(index < text.length && text[index] == '"') { "expected string at $index" }
            index++
            val sb = StringBuilder()
            while (index < text.length && text[index] != '"') {
                when (val ch = text[index]) {
                    '\\' -> {
                        index++
                        when (val esc = text[index]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                val hex = text.substring(index + 1, index + 5)
                                sb.append(hex.toInt(16).toChar())
                                index += 4
                            }
                            else -> sb.append(esc)
                        }
                    }
                    else -> sb.append(ch)
                }
                index++
            }
            index++ // closing quote
            return sb.toString()
        }

        private fun readNumber(): Number {
            val start = index
            if (index < text.length && text[index] == '-') index++
            while (index < text.length && (text[index].isDigit() || text[index] in ".eE+-")) index++
            val slice = text.substring(start, index)
            return if (slice.contains('.') || slice.contains('e') || slice.contains('E')) {
                slice.toDouble()
            } else {
                slice.toLong()
            }
        }
    }
}
