@file:Suppress("MagicNumber")

package com.frmln.camera.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal class LocationProvider(private val context: Context) : LocationListener {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var cached: Location? = null
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { stop() }
    private var next = 0L
    private var active = false

    private fun allowed() =
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun fresh(): Location? =
        cached?.takeIf {
            active && allowed() &&
                SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..300000000000L
        }

    @android.annotation.SuppressLint("MissingPermission")
    fun refresh(enabled: Boolean) {
        active = enabled && allowed()
        if (!active) {
            stop()
            cached = null
            return
        }
        if (fresh() != null || SystemClock.elapsedRealtime() < next)return
        next = SystemClock.elapsedRealtime() + 60000
        runCatching {
            cached =
                listOf(LocationManager.PASSIVE_PROVIDER, LocationManager.NETWORK_PROVIDER)
                    .mapNotNull { manager?.getLastKnownLocation(it) }.maxByOrNull { it.elapsedRealtimeNanos }
            if (fresh() == null) {
                manager?.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    60000L,
                    0f,
                    this,
                    Looper.getMainLooper(),
                )
                handler.postDelayed(expire, 15000)
            }
        }
    }

    override fun onLocationChanged(location: Location) {
        if (active)cached = location
        stop()
    }

    @Deprecated("Legacy callback")
    override fun onStatusChanged(
        provider: String?,
        status: Int,
        extras: Bundle?,
    ) = Unit

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    private fun stop() {
        handler.removeCallbacks(expire)
        runCatching { manager?.removeUpdates(this) }
    }
}
