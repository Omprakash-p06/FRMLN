package com.frmln.camera.camera

import com.frmln.camera.BuildConfig
import com.frmln.camera.ui.CameraUiState

/**
 * Pure JVM-testable C2PA manifest JSON builder (SRS §4.5).
 * Builds canonical JSON without Android org.json stubs so unit tests execute on plain JVM.
 */
internal object C2paManifestBuilder {
    private const val DIGITAL_CAPTURE_URI = "http://cv.iptc.org/newscodes/digitalsourcetype/digitalCapture"

    data class ManifestSpec(
        val fileName: String,
        val isJpeg: Boolean,
        val lookName: String,
        val ratioLabel: String,
        val lutTitle: String? = null,
        val lutSha256: String? = null,
        val lutMix: Int = 0,
        val aebOffset: Int? = null,
        val combinedRawJpg: Boolean = false,
        val exif: Map<String, String> = emptyMap(),
        val appVersion: String = BuildConfig.VERSION_NAME,
    )

    fun fromState(
        fileName: String,
        isJpeg: Boolean,
        state: CameraUiState,
        aebOffset: Int? = null,
        combinedRawJpg: Boolean = false,
    ): ManifestSpec =
        ManifestSpec(
            fileName = fileName,
            isJpeg = isJpeg,
            lookName = state.look.name,
            ratioLabel = state.ratio.label,
            lutTitle = state.cube?.title,
            lutSha256 = state.lutId.takeIf { it.isNotBlank() },
            lutMix = state.mix,
            aebOffset = aebOffset,
            combinedRawJpg = combinedRawJpg,
        )

    fun buildJson(spec: ManifestSpec): String {
        val actions = mutableListOf<String>()
        actions +=
            jsonObject(
                "action" to jsonString("c2pa.created"),
                "digitalSourceType" to jsonString(DIGITAL_CAPTURE_URI),
            )

        if (spec.isJpeg) {
            val params =
                mutableListOf(
                    "frmln.look" to jsonString(spec.lookName),
                    "frmln.ratio" to jsonString(spec.ratioLabel),
                )
            if (!spec.lutTitle.isNullOrBlank() && !spec.lutSha256.isNullOrBlank() && spec.lutMix > 0) {
                params +=
                    "frmln.lut" to
                    jsonObject(
                        "title" to jsonString(spec.lutTitle),
                        "sha256" to jsonString(spec.lutSha256),
                    )
                params += "frmln.lutMix" to spec.lutMix.toString()
            }
            if (spec.aebOffset != null) {
                params += "frmln.aeb" to spec.aebOffset.toString()
            }
            if (spec.combinedRawJpg) {
                params += "frmln.combined" to "true"
            }
            actions +=
                jsonObject(
                    "action" to jsonString("c2pa.adjustedColor"),
                    "parameters" to jsonObjectList(params),
                )
        }

        val agent =
            jsonObject(
                "name" to jsonString("FRMLN Camera"),
                "version" to jsonString(spec.appVersion),
            )
        val assertion =
            jsonObject(
                "label" to jsonString("c2pa.actions.v2"),
                "data" to jsonObject("actions" to jsonArray(actions)),
            )

        val assertions = mutableListOf(assertion)
        if (spec.exif.isNotEmpty()) {
            val fields = spec.exif.map { (key, value) -> key to jsonString(value) }
            assertions += jsonObject("label" to jsonString("stds.exif"), "data" to jsonObjectList(fields))
        }
        return jsonObject(
            "claim_generator" to jsonString("FRMLN_Camera/${spec.appVersion}"),
            "claim_generator_info" to jsonArray(listOf(agent)),
            "title" to jsonString(spec.fileName),
            "assertions" to jsonArray(assertions),
        )
    }

    private fun jsonObject(vararg entries: Pair<String, String>): String = jsonObjectList(entries.asList())

    private fun jsonObjectList(entries: List<Pair<String, String>>): String =
        entries.joinToString(separator = ",", prefix = "{", postfix = "}") { (k, v) ->
            "${jsonString(k)}:$v"
        }

    private fun jsonArray(items: List<String>): String =
        items.joinToString(
            separator = ",",
            prefix = "[",
            postfix = "]",
        )

    private fun jsonString(value: String): String =
        buildString(value.length + 2) {
            append('"')
            for (ch in value) {
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> {
                        if (ch.code < CONTROL_CHAR_LIMIT) {
                            append("\\u%04x".format(ch.code))
                        } else {
                            append(ch)
                        }
                    }
                }
            }
            append('"')
        }

    private const val CONTROL_CHAR_LIMIT = 0x20
}
