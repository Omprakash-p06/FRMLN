package com.frmln.camera.location

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationSettingsTest {
    @Test
    fun restoresPreferenceWithoutPermission() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("geo_test", 0)
        prefs.edit().clear().apply()
        assertFalse(LocationSettings(prefs).enabled)
        LocationSettings(prefs).enabled = true
        assertTrue(LocationSettings(prefs).enabled)
        LocationSettings(prefs).enabled = false
        assertFalse(LocationSettings(prefs).enabled)
    }
}
