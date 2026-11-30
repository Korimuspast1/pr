package com.scanner.app.domain

import kotlin.math.sqrt

/**
 * Ray/mesh picking and measurement maths for the model viewer.
 *
 * The renderer provides a world-space ray from a screen tap; this use case finds
 * the closest triangle hit using a bounding-volume hierarchy built once per
 * model (GLB triangle counts are small enough for an on-demand BVH).
 */
class MeasureModelUseCase {

    private class BvhNode {
        var minX = 0f; var minY = 0f; var minZ = 0f
        var maxX = 0f; var maxY = 0f; var maxZ = 0f
        var left = -1
        var right = -1
        var start = 0
        var count = 0
    }

    private var positions: FloatArray = FloatArray(0)
    private var indices: IntArray = IntArray(0)
    private val nodes = ArrayList<BvhNode>()
    private var order: IntArray = IntArray(0)

    fun setGeometry(geometry: MeshGeometry) {
        positions = geometry.positions
        indices = geometry.indices
        nodes.clear()
        val triangleCount = indices.size / 3
        order = IntArray(triangleCount) { it }
        if (triangleCount > 0) build(0, triangleCount)
    }

    private fun build(start: Int, count: Int): Int {
        val node = BvhNode()
        node.start = start
        node.count = count
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in start until start + count) {
            val t = order[i] * 3
            for (vertex in 0 until 3) {
                val idx = indices[t + vertex] * 3
                val x = positions[idx]; val y = positions[idx + 1]; val z = positions[idx + 2]
                if (x < minX) minX = x; if (y < minY) minY = y; if (z < minZ) minZ = z
                if (x > maxX) maxX = x; if (y > maxY) maxY = y; if (z > maxZ) maxZ = z
            }
        }
        node.minX = minX; node.minY = minY; node.minZ = minZ
        node.maxX = maxX; node.maxY = maxY; node.maxZ = maxZ
        nodes.add(node)
        val nodeIndex = nodes.size - 1
        if (count <= 8) return nodeIndex

        // Split on the longest axis at the median of centroids (simple median
        // split keeps construction O(n log n) on device).
        val axis = when {
            (maxX - minX) >= (maxY - minY) && (maxX - minX) >= (maxZ - minZ) -> 0
            (maxY - minY) >= (maxZ - minZ) -> 1
            else -> 2
        }
        val slice = order.copyOfRange(start, start + count)
        val centroid = FloatArray(slice.size)
        for (i in slice.indices) {
            val t = slice[i] * 3
            var sum = 0f
            for (vertex in 0 until 3) {
                sum += positions[indices[t + vertex] * 3 + axis]
            }
            centroid[i] = sum / 3f
        }
        // Sort proxy triangle ids by centroid on the split axis. IntArray has no
        // sortBy, so sort an index permutation and remap it.
        val permutation = slice.indices.sortedBy { centroid[it] }
        val ordered = IntArray(slice.size) { slice[permutation[it]] }
        ordered.copyInto(order, start)
        val half = count / 2
        val left = build(start, half)
        val right = build(start + half, count - half)
        nodes[nodeIndex].left = left
        nodes[nodeIndex].right = right
        return nodeIndex
    }

    /** Returns the nearest hit point (x, y, z) or null. */
    fun pick(origin: FloatArray, direction: FloatArray): FloatArray? {
        if (nodes.isEmpty()) return null
        val dir = normalize(direction)
        var bestT = Float.MAX_VALUE
        var bestPoint: FloatArray? = null

        val stack = ArrayDeque<Int>()
        stack.addLast(0)
        while (stack.isNotEmpty()) {
            val node = nodes[stack.removeLast()]
            if (!intersectsAabb(origin, dir, node, bestT)) continue
            if (node.left < 0) {
                for (i in node.start until node.start + node.count) {
                    val tri = order[i] * 3
                    val hit = intersectTriangle(origin, dir, tri)
                    if (hit != null && hit[3] < bestT) {
                        bestT = hit[3]
                        bestPoint = floatArrayOf(hit[0], hit[1], hit[2])
                    }
                }
            } else {
                stack.addLast(node.left)
                stack.addLast(node.right)
            }
        }
        return bestPoint
    }

    private fun intersectsAabb(origin: FloatArray, dir: FloatArray, node: BvhNode, maxT: Float): Boolean {
        var tmin = 0f
        var tmax = maxT
        val o = origin
        val d = dir
        val mins = floatArrayOf(node.minX, node.minY, node.minZ)
        val maxs = floatArrayOf(node.maxX, node.maxY, node.maxZ)
        for (axis in 0 until 3) {
            if (kotlin.math.abs(d[axis]) < 1e-8f) {
                if (o[axis] < mins[axis] || o[axis] > maxs[axis]) return false
            } else {
                var t1 = (mins[axis] - o[axis]) / d[axis]
                var t2 = (maxs[axis] - o[axis]) / d[axis]
                if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
                tmin = maxOf(tmin, t1)
                tmax = minOf(tmax, t2)
                if (tmin > tmax) return false
            }
        }
        return true
    }

    /** Möller–Trumbore; returns (x, y, z, t). */
    private fun intersectTriangle(origin: FloatArray, dir: FloatArray, tri: Int): FloatArray? {
        val ax = positions[indices[tri] * 3]
        val ay = positions[indices[tri] * 3 + 1]
        val az = positions[indices[tri] * 3 + 2]
        val bx = positions[indices[tri + 1] * 3]
        val by = positions[indices[tri + 1] * 3 + 1]
        val bz = positions[indices[tri + 1] * 3 + 2]
        val cx = positions[indices[tri + 2] * 3]
        val cy = positions[indices[tri + 2] * 3 + 1]
        val cz = positions[indices[tri + 2] * 3 + 2]

        val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
        val e2x = cx - ax; val e2y = cy - ay; val e2z = cz - az
        val px = dir[1] * e2z - dir[2] * e2y
        val py = dir[2] * e2x - dir[0] * e2z
        val pz = dir[0] * e2y - dir[1] * e2x
        val det = e1x * px + e1y * py + e1z * pz
        if (kotlin.math.abs(det) < 1e-9f) return null
        val invDet = 1f / det
        val tx = origin[0] - ax; val ty = origin[1] - ay; val tz = origin[2] - az
        val u = (tx * px + ty * py + tz * pz) * invDet
        if (u < 0f || u > 1f) return null
        val qx = ty * e1z - tz * e1y
        val qy = tz * e1x - tx * e1z
        val qz = tx * e1y - ty * e1x
        val v = (dir[0] * qx + dir[1] * qy + dir[2] * qz) * invDet
        if (v < 0f || u + v > 1f) return null
        val t = (e2x * qx + e2y * qy + e2z * qz) * invDet
        if (t <= 0f) return null
        return floatArrayOf(origin[0] + dir[0] * t, origin[1] + dir[1] * t, origin[2] + dir[2] * t, t)
    }

    private fun normalize(v: FloatArray): FloatArray {
        val len = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        if (len < 1e-8f) return floatArrayOf(0f, 0f, -1f)
        return floatArrayOf(v[0] / len, v[1] / len, v[2] / len)
    }
}
