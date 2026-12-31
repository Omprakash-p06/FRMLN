package com.frmln.imaging

import org.json.JSONObject

data class EditRecipe(
    val mode: SourceMode = SourceMode.JPG_ONLY,
    val values: Map<String, Float> = mapOf("Fusion" to 65f, "Upscale sharpness" to 35f, "Look intensity" to 100f),
    val ratio: String = "Free",
    val turns: Int = 0,
    val look: String = "None",
    val factor: Float = 1f,
    val branded: Boolean = false,
    val branding: BrandingConfig = BrandingConfig(),
) {
    operator fun get(name: String) = values[name] ?: 0f

    fun json(): String {
        val b = branding
        return JSONObject().put("version", 1).put("source", mode.name).put("values", JSONObject(values))
            .put(
                "ratio",
                ratio,
            ).put("turns", turns).put("look", look).put("scale", factor.toDouble()).put("frame", branded)
            .put("template", b.template.name).put("type", b.fontStyle.name).put("ink", b.overlayInk.name)
            .put("device", b.showDeviceModel).put("lookBadge", b.showLookBadge).put("dot", b.showAccentDot)
            .put("exif", b.showExif).put("location", b.showLocation).put("time", b.showDateTime)
            .put("signature", b.customSignature).put("fade", b.scrim).toString()
    }

    companion object {
        fun parse(text: String): EditRecipe {
            val j = JSONObject(text)
            require(j.getInt("version") == 1)
            val o = j.getJSONObject("values")
            return EditRecipe(
                SourceMode.valueOf(j.getString("source")),
                o.keys().asSequence().associateWith { o.getDouble(it).toFloat() },
                j.getString("ratio"),
                j.getInt("turns"),
                j.getString("look"),
                j.getDouble("scale").toFloat(),
                j.getBoolean("frame"),
                BrandingConfig(
                    BrandingTemplate.valueOf(j.getString("template")),
                    runCatching { WatermarkFontStyle.valueOf(j.getString("type")) }
                        .getOrDefault(WatermarkFontStyle.MONO_PRO),
                    j.getBoolean(
                        "exif",
                    ),
                    j.getBoolean(
                        "device",
                    ),
                    j.getBoolean(
                        "time",
                    ),
                    j.getBoolean("lookBadge"), j.getBoolean("dot"), j.getString("signature"),
                    OverlayInk.valueOf(j.getString("ink")), j.getBoolean("location"), j.getBoolean("fade"),
                ),
            )
        }
    }
}

class History<T>(initial: T) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()
    var value = initial
        private set

    fun change(next: T): T {
        if (value != next) {
            if (past.size >= 100)past.removeFirst()
            past.addLast(value)
            future.clear()
            value = next
        }
        return value
    }

    fun undo(): T {
        if (past.isNotEmpty()) {
            future.addLast(value)
            value = past.removeLast()
        }
        return value
    }

    fun redo(): T {
        if (future.isNotEmpty()) {
            past.addLast(value)
            value = future.removeLast()
        }
        return value
    }
}
