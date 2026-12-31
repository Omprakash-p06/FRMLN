@file:Suppress("NestedBlockDepth")

package com.frmln.camera.queue

import android.content.Context
import android.location.Location
import com.frmln.camera.camera.CaptureMetadata
import com.frmln.camera.camera.Crop
import com.frmln.camera.camera.PhotoCredentials
import com.frmln.camera.camera.publishPhoto
import com.frmln.camera.ui.CameraUiState
import com.frmln.imaging.ImagingSession
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File

internal suspend fun developJob(
    ctx: Context,
    dir: File,
    j: JSONObject,
    session: ImagingSession,
) {
    val name = dir.name
    val dng = File(dir, "$name.dng")
    if (!j.optBoolean("published")) {
        if (!runCatching { PhotoCredentials.valid(dng) }.getOrDefault(false)) {
            runCatching { PhotoCredentials.signWithJson(dng, j.getString("dngClaim")) }
                .onFailure { android.util.Log.w("FRMLN", "Publishing unsigned negative", it) }
        }
        ctx.publishPhoto(dng, dng.name, "image/x-adobe-dng")
        DevelopQueueCoordinator.store(ctx).save(dir, j.put("published", true))
    }
    val jpg = File(dir, "$name.jpg")
    val params =
        DataInputStream(File(dir, "settings").inputStream().buffered()).use {
                input ->
            FloatArray(input.readInt()) { input.readFloat() }
        }
    val crop = Crop(j.getInt("x"), j.getInt("y"), j.getInt("w"), j.getInt("h"))
    withContext(session.thread.dispatcher) {
        session.manager.develop(File(dir, "sensor"), j.getInt("width") to j.getInt("height"), crop, params, jpg)
    }
    val tags = j.getJSONObject("tags")
    val gps =
        j.optJSONObject("gps")?.let { g ->
            Location(g.getString("provider")).apply {
                latitude = g.getDouble("lat")
                longitude = g.getDouble("lon")
                time = g.getLong("time")
                if (g.has("alt"))altitude = g.getDouble("alt")
                extras =
                    android.os.Bundle().apply {
                        if (g.has("magnetic"))putFloat("magnetic", g.getDouble("magnetic").toFloat())
                        if (g.has("hdop"))putDouble("hdop", g.getDouble("hdop"))
                    }
            }
        }
    CaptureMetadata(tags.keys().asSequence().associateWith { tags.getString(it) }).write(jpg, CameraUiState(gps = gps))
    PhotoCredentials.signWithJson(jpg, j.getString("jpgClaim"))
    ctx.publishPhoto(jpg, jpg.name, "image/jpeg")
}
