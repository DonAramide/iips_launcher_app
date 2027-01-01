package com.iips.launcher.security

import android.os.Build

/**
 * UROVO i5300 units report manufacturer HXY. The SDK scanner uses camera id 0
 * for the front camera and camera id 1 for the back camera.
 */
internal object UrovoDevice {
    fun isUrovoDevice(
        brand: String? = Build.BRAND,
        manufacturer: String? = Build.MANUFACTURER,
        model: String? = Build.MODEL,
    ): Boolean {
        val identity = listOf(brand, manufacturer, model).joinToString(" ") { it.orEmpty() }
        return identity.contains("urovo", ignoreCase = true) ||
            identity.contains("hxy", ignoreCase = true) ||
            model.equals("i5300", ignoreCase = true) ||
            model.equals("i5000", ignoreCase = true) ||
            model.equals("i2000", ignoreCase = true)
    }

    fun preferFrontCamera(hasBackCamera: Boolean, hasFrontCamera: Boolean): Boolean =
        !hasBackCamera && hasFrontCamera
}
