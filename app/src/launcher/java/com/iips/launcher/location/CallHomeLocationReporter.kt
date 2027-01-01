package com.iips.launcher.location

import android.content.Context
import android.util.Log
import com.iips.launcher.core.HardwareProvider
import com.iips.launcher.network.ConfigService
import com.iips.launcher.network.models.MdmEventRequest
import com.iips.launcher.storage.SecurePreferences
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Gate F keeps GPS off the fleet heartbeat body. Call-home still reports
 * coordinates through LOCATION_REPORT so the portal Latest report location updates.
 */
object CallHomeLocationReporter {
    private const val TAG = "CallHomeLocation"
    private const val MIN_INTERVAL_MS = 25_000L
    private val lastHttpReportAt = AtomicLong(0L)
    private val inFlight = AtomicBoolean(false)

    suspend fun reportOverHttp(context: Context, configService: ConfigService) {
        val now = System.currentTimeMillis()
        if (now - lastHttpReportAt.get() < MIN_INTERVAL_MS) return
        if (!inFlight.compareAndSet(false, true)) return
        try {
            reportOverHttpLocked(context, configService, now)
        } finally {
            inFlight.set(false)
        }
    }

    private suspend fun reportOverHttpLocked(
        context: Context,
        configService: ConfigService,
        now: Long,
    ) {
        val token = SecurePreferences.getDeviceToken(context) ?: return
        val location = DeviceLocationResolver.current(context)
        if (location == null) {
            Log.w(TAG, "HTTP call-home has no current location")
            return
        }
        val payload = mutableMapOf<String, Any>(
            "latitude" to location.latitude,
            "longitude" to location.longitude,
            "lat" to location.latitude,
            "lng" to location.longitude,
            "provider" to (location.provider ?: "gps"),
        )
        if (location.hasAccuracy()) {
            payload["accuracy"] = location.accuracy.toDouble()
        }
        HardwareProvider.getCurrentIpAddress(context)?.let { payload["ip_address"] = it }
        try {
            val response = configService.sendEvent(
                "Bearer $token",
                MdmEventRequest(type = "LOCATION_REPORT", payload = payload),
            )
            if (response.isSuccessful) {
                lastHttpReportAt.set(now)
                Log.i(TAG, "HTTP LOCATION_REPORT ${location.latitude},${location.longitude} provider=${location.provider}")
            } else {
                Log.e(TAG, "HTTP LOCATION_REPORT failed code=${response.code()}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "HTTP LOCATION_REPORT error", e)
        }
    }
}
