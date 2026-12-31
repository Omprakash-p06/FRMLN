@file:Suppress("MagicNumber")

package com.frmln.camera.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.math.hypot

internal data class Fix(val elapsed: Long, val accuracy: Float) {
    fun valid(now: Long) = now - elapsed in 0..60_000L && accuracy in 0f..100f

    fun replaces(
        previous: Fix?,
        now: Long,
    ): Boolean =
        valid(now) &&
            (
                previous == null || !previous.valid(now) ||
                    accuracy < previous.accuracy ||
                    (elapsed > previous.elapsed && (accuracy == previous.accuracy || now - previous.elapsed > 30_000))
            )
}

@Suppress("TooManyFunctions")
internal class LocationTracker(private val context: Context) : LocationListener, SensorEventListener {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var active = false
    private var best: Location? = null
    private var heading: Float? = null
    private var hdop: Pair<Long, Double>? = null
    private val nmea =
        OnNmeaMessageListener { sentence, _ ->
            val fields = sentence.substringBefore('*').split(',')
            if (active && fields.first().endsWith("GGA") && fields.getOrNull(6) != "0") {
                fields.getOrNull(8)?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }?.let {
                    hdop = SystemClock.elapsedRealtime() to it
                }
            }
        }

    fun permitted() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun refresh(enabled: Boolean) {
        val start = enabled && permitted()
        if (start == active) return
        active = start
        if (!start) {
            manager?.removeUpdates(this)
            runCatching { manager?.removeNmeaListener(nmea) }
            sensors?.unregisterListener(this)
            best = null
            heading = null
            hdop = null
            return
        }
        listen(LocationManager.GPS_PROVIDER)
        if (Build.VERSION.SDK_INT < 31 || !listen(LocationManager.FUSED_PROVIDER)) {
            listen(LocationManager.NETWORK_PROVIDER)
        }
        runCatching { manager?.addNmeaListener(nmea, Handler(Looper.getMainLooper())) }
        sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    @SuppressLint("MissingPermission")
    private fun listen(provider: String): Boolean =
        runCatching {
            val service = requireNotNull(manager)
            service.requestLocationUpdates(provider, 2000L, 1f, this, Looper.getMainLooper())
            service.getLastKnownLocation(provider)?.let(::onLocationChanged)
            service.isProviderEnabled(provider)
        }.getOrDefault(false)

    private fun Location.fix() = Fix(elapsedRealtimeNanos / 1_000_000, if (hasAccuracy()) accuracy else Float.NaN)

    override fun onLocationChanged(location: Location) {
        if (active && location.fix().replaces(best?.fix(), SystemClock.elapsedRealtime())) best = Location(location)
    }

    fun fresh(): Location? {
        val now = SystemClock.elapsedRealtime()
        val fix = best?.takeIf { active && permitted() && it.fix().valid(now) } ?: return null
        val data = Bundle()
        heading?.let { data.putFloat("magnetic", it) }
        hdop?.takeIf {
            fix.provider == LocationManager.GPS_PROVIDER && kotlin.math.abs(fix.fix().elapsed - it.first) < 3000
        }?.let { data.putDouble("hdop", it.second) }
        return Location(fix).apply { extras = data }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rotation = FloatArray(9)
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        heading =
            if (active && event.accuracy != SensorManager.SENSOR_STATUS_UNRELIABLE &&
                hypot(rotation[2], rotation[5]) > 0.1f
            ) {
                val angle = kotlin.math.atan2(-rotation[2], -rotation[5])
                ((Math.toDegrees(angle.toDouble()) + 360) % 360).toFloat()
            } else {
                null
            }
    }

    override fun onAccuracyChanged(
        sensor: Sensor?,
        accuracy: Int,
    ) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    @Deprecated("Legacy callback")
    override fun onStatusChanged(
        provider: String?,
        status: Int,
        extras: Bundle?,
    ) = Unit
}
