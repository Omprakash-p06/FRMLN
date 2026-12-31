package com.frmln.camera.update

import org.json.JSONArray
import org.json.JSONObject

internal data class Release(
    val version: String,
    val assetId: Long,
    val bytes: Long,
    val digest: String,
)

private val pattern = Regex("""(\d+)\.(\d+)\.(\d+)(?:-rc\.(\d+))?""")

internal fun versionKey(name: String): List<Int>? {
    val match = pattern.matchEntire(name)
    return match?.groupValues?.drop(1)?.map {
        if (it.isEmpty()) Int.MAX_VALUE else it.toIntOrNull() ?: return null
    }
}

private val order =
    compareBy<List<Int>>({ it[0] }, { it[1] }, { it[2] }, { it[3] })

internal fun latestRelease(
    json: String,
    installed: String,
): Release? {
    val current = requireNotNull(versionKey(installed))
    val releases = JSONArray(json)
    val candidates =
        (0 until releases.length()).mapNotNull { index ->
            val entry = releases.getJSONObject(index)
            val name = entry.optString("tag_name").removePrefix("v")
            val key = versionKey(name) ?: return@mapNotNull null
            val preview = entry.optBoolean("prerelease") || "-rc." in name
            if (entry.optBoolean("draft") || (preview && "-rc." !in installed)) return@mapNotNull null
            key to entry
        }
    val (key, entry) = candidates.maxWithOrNull(compareBy(order) { it.first }) ?: return null
    return entry.takeIf { order.compare(key, current) > 0 }?.apk()
}

private fun JSONObject.apk(): Release {
    val name = getString("tag_name").removePrefix("v")
    val assets = getJSONArray("assets")
    val apk =
        (0 until assets.length()).map { assets.getJSONObject(it) }
            .singleOrNull { it.optString("name") == "FRMLN-v$name.apk" }
    requireNotNull(apk)
    val digest = apk.getString("digest")
    require(digest.matches(Regex("sha256:[a-f0-9]{64}")))
    return Release(name, apk.getLong("id"), apk.getLong("size"), digest.substringAfter(':')).also {
        require(it.assetId > 0 && it.bytes in 1..MAX_APK_BYTES)
    }
}

private const val MAX_APK_BYTES = 200L * 1024 * 1024
