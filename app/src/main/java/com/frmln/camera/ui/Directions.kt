package com.frmln.camera.ui

import android.content.Context
import org.json.JSONArray
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

@Suppress("MagicNumber")
internal object Directions {
    private val cache = mutableMapOf<LookId, Cube>()

    @Synchronized
    fun load(
        context: Context,
        look: LookId,
    ): Cube =
        cache.getOrPut(look) {
            val assets = context.assets
            val info =
                JSONArray(
                    assets.open("luts/looks.json").bufferedReader().use { it.readText() },
                ).getJSONObject(look.ordinal)
            require(info.getString("title") == look.name)
            val raw = assets.open("luts/" + info.getString("asset")).use { it.readBytes() }
            val digest = MessageDigest.getInstance("SHA-256").digest(raw).joinToString("") { "%02x".format(it) }
            require(digest == info.getString("sha256") && raw.size == 33 * 33 * 33 * 12)
            val data = FloatArray(raw.size / 4)
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(data)
            Cube(look.name, 33, FloatArray(3), FloatArray(3) { 1f }, data)
        }
}
