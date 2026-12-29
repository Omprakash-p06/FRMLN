@file:Suppress("MagicNumber")

package com.frmln.camera.ui

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class CubeStore(root: File) {
    private val dir = File(root, "luts")

    fun ids() = dir.list().orEmpty().filter { it.matches(Regex("[0-9a-f]{64}")) }.sorted()

    private fun hash(b: ByteArray) =
        MessageDigest.getInstance(
            "SHA-256",
        ).digest(b).joinToString("") { "%02x".format(it) }

    @Synchronized
    fun save(
        input: InputStream,
        name: String,
    ): String {
        dir.mkdirs()
        val stream = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (true) {
            val count = input.read(chunk)
            if (count < 0)break
            require(stream.size() + count <= CubeLutParser.LIMIT) { "File exceeds 16 MiB" }
            stream.write(chunk, 0, count)
        }
        val bytes = stream.toByteArray()
        val cube = CubeLutParser.parse(bytes, name)
        val id = hash(bytes)
        if (id in ids())return id
        require(ids().size < 8) { "Eight LUT limit" }
        val tmp = File(dir, "pending")
        tmp.mkdirs()
        val data = ByteBuffer.allocate(cube.data.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        data.asFloatBuffer().put(cube.data)
        File(tmp, "rgb").writeBytes(data.array())
        val meta =
            JSONObject().put("title", cube.title).put("size", cube.n).put("sha256", hash(data.array()))
                .put("id", id).put("createdAt", System.currentTimeMillis()).put("sourceBytes", bytes.size)
                .put(
                    "domainMin",
                    org.json.JSONArray(cube.low.toList()),
                ).put("domainMax", org.json.JSONArray(cube.high.toList()))
        File(tmp, "meta").writeText(meta.toString())
        check(tmp.renameTo(File(dir, id)))
        return id
    }

    fun delete(id: String) {
        require(id in ids())
        val path = File(dir, id)
        File(path, "meta").delete()
        File(path, "rgb").delete()
        check(path.delete())
    }

    fun title(id: String) = meta(id).getString("title")

    private fun meta(id: String): JSONObject {
        require(id in ids())
        return JSONObject(File(dir, "$id/meta").readText())
    }

    fun read(id: String): Cube {
        val info = meta(id)
        val n = info.getInt("size")
        require(n in listOf(17, 33, 65))
        val bytes = File(dir, "$id/rgb").readBytes()
        check(bytes.size == 12 * n * n * n && hash(bytes) == info.getString("sha256"))
        val data = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(data)

        fun bound(key: String) = FloatArray(3) { info.getJSONArray(key).getDouble(it).toFloat() }
        return Cube(info.getString("title"), n, bound("domainMin"), bound("domainMax"), data)
    }
}
