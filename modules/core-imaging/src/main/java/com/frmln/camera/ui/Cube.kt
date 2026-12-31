@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import kotlin.math.min

class Cube(val title: String, val n: Int, val low: FloatArray, val high: FloatArray, val data: FloatArray) {
    fun sample(rgb: FloatArray): FloatArray {
        val step = intArrayOf(1, n, n * n)
        var base = 0
        val f =
            FloatArray(3) { i ->
                val t = ((rgb[i] - low[i]) / (high[i] - low[i])).coerceIn(0f, 1f) * (n - 1)
                val j = min(t.toInt(), n - 2)
                base += step[i] * j
                t - j
            }
        val order = f.indices.sortedByDescending { f[it] }
        return FloatArray(3) { c ->
            var off = 3 * base + c
            var v = data[off]
            for (axis in order) {
                val next = off + step[axis] * 3
                v += f[axis] * (data[next] - data[off])
                off = next
            }
            v
        }
    }

    fun pack(
        params: FloatArray,
        mix: Int,
    ): FloatArray {
        if (mix == 0)return params
        val start = params.size
        val out = params.copyOf(start + 6 + data.size)
        out[29] = start.toFloat()
        out[30] = n.toFloat()
        out[31] = mix / 100f
        low.copyInto(out, start)
        high.copyInto(out, start + 3)
        data.copyInto(out, start + 6)
        return out
    }
}

object CubeLutParser {
    const val LIMIT = 16777216
    private val separator = Regex("\\s+")

    private fun triple(row: List<String>): FloatArray {
        require(row.size == 3) { "Expected RGB triplet" }
        return FloatArray(3) { row[it].toFloatOrNull()?.takeIf(Float::isFinite) ?: error("Invalid RGB value") }
    }

    @Suppress("CyclomaticComplexMethod")
    fun parse(
        bytes: ByteArray,
        name: String,
    ): Cube {
        require(bytes.size <= LIMIT) { "File exceeds 16 MiB" }
        var title = name
        var size = 0
        var low = FloatArray(3)
        var high = FloatArray(3) { 1f }
        var data = FloatArray(0)
        var count = 0
        val seen = mutableSetOf<String>()
        bytes.inputStream().bufferedReader().forEachLine { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isBlank())return@forEachLine
            val tokens = line.split(separator, limit = 5)
            val key = tokens.first()
            if (key.first().isLetter())require(count == 0 && seen.add(key)) { "Duplicate or late directive" }
            when (key) {
                "TITLE" -> {
                    val quoted = line.substringAfter("TITLE").trim()
                    require(
                        quoted.length >= 2 && quoted.first() == '"' && quoted.last() == '"',
                    ) { "Expected quoted title" }
                    title = quoted.drop(1).dropLast(1).ifBlank { name }
                }
                "DOMAIN_MIN" -> low = triple(tokens.drop(1))
                "DOMAIN_MAX" -> high = triple(tokens.drop(1))
                "LUT_3D_SIZE" -> {
                    size = tokens.drop(1).singleOrNull()?.toIntOrNull() ?: 0
                    require(size in listOf(17, 33, 65)) { "Use a 17, 33 or 65 point 3D cube" }
                    data = FloatArray(3 * size * size * size)
                }
                else -> {
                    require(count < data.size) { "Unexpected row or missing LUT_3D_SIZE" }
                    triple(tokens).copyInto(data, count)
                    count += 3
                }
            }
        }
        require(count > 0 && count == data.size) { "Incomplete cube" }
        require(low.indices.all { low[it] < high[it] && (high[it] - low[it]).isFinite() }) { "Invalid domain" }
        return Cube(title.filter { it.code in 32..126 }.take(64).ifBlank { "Untitled" }, size, low, high, data)
    }
}
