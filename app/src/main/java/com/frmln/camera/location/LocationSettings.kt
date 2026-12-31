package com.frmln.camera.location

import android.content.SharedPreferences
import androidx.core.content.edit

internal class LocationSettings(private val prefs: SharedPreferences) {
    var enabled: Boolean
        get() = prefs.getBoolean("geotagEnabled", false)
        set(value) = prefs.edit { putBoolean("geotagEnabled", value) }
}
