package com.iips.launcher.location

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class ValidatedFix(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val satellitesInUse: Int?,
    val satellitesInView: Int?,
    val fixQuality: Int?,
    val hdop: Double?,
    val observationWallMs: Long,
    val observationElapsedMs: Long,
    val sourceSentence: String,
)

object NmeaFixValidator {
    private val ACCEPTED_GGA_QUALITY = setOf(1, 2, 3, 4, 5)
    private val REJECTED_MODES = setOf("E", "N", "S", "M")

    fun isFresh(observationElapsedMs: Long, nowElapsedMs: Long, thresholdMs: Long): Boolean {
        if (observationElapsedMs <= 0L) return false
        val age = nowElapsedMs - observationElapsedMs
        return age in 0..thresholdMs
    }

    fun validateGga(
        gga: GgaObservation,
        nowElapsedMs: Long,
        freshnessThresholdMs: Long,
    ): ValidatedFix? {
        val quality = gga.fixQuality ?: return null
        if (quality !in ACCEPTED_GGA_QUALITY) return null
        val lat = gga.latitude ?: return null
        val lng = gga.longitude ?: return null
        if (!coordinatesInRange(lat, lng)) return null
        if (!isFresh(gga.receivedElapsedMs, nowElapsedMs, freshnessThresholdMs)) return null
        return ValidatedFix(
            latitude = lat,
            longitude = lng,
            altitudeMeters = gga.altitudeMeters,
            speedMetersPerSecond = null,
            bearingDegrees = null,
            satellitesInUse = gga.satellitesInUse,
            satellitesInView = null,
            fixQuality = quality,
            hdop = gga.hdop,
            observationWallMs = gga.receivedWallMs,
            observationElapsedMs = gga.receivedElapsedMs,
            sourceSentence = "GGA",
        )
    }

    fun validateRmc(
        rmc: RmcObservation,
        nowElapsedMs: Long,
        freshnessThresholdMs: Long,
    ): ValidatedFix? {
        if (!rmc.status.equals("A", ignoreCase = true)) return null
        val mode = rmc.mode?.uppercase()
        if (mode != null && mode in REJECTED_MODES) return null
        val lat = rmc.latitude ?: return null
        val lng = rmc.longitude ?: return null
        if (!coordinatesInRange(lat, lng)) return null
        if (!isFresh(rmc.receivedElapsedMs, nowElapsedMs, freshnessThresholdMs)) return null
        return ValidatedFix(
            latitude = lat,
            longitude = lng,
            altitudeMeters = null,
            speedMetersPerSecond = rmc.speedMetersPerSecond,
            bearingDegrees = rmc.bearingDegrees,
            satellitesInUse = null,
            satellitesInView = null,
            fixQuality = null,
            hdop = null,
            observationWallMs = observationWallMs(rmc.utcDate, rmc.utcTime, rmc.receivedWallMs),
            observationElapsedMs = rmc.receivedElapsedMs,
            sourceSentence = "RMC",
        )
    }

    fun consistent(gga: ValidatedFix, rmc: ValidatedFix, maxDistanceMeters: Double): Boolean {
        if (gga.sourceSentence != "GGA" || rmc.sourceSentence != "RMC") return false
        return distanceMeters(gga.latitude, gga.longitude, rmc.latitude, rmc.longitude) <= maxDistanceMeters
    }

    fun sameEpoch(gga: GgaObservation?, rmc: RmcObservation?, maxDeltaMs: Long = 1_500L): Boolean {
        if (gga == null || rmc == null) return false
        val ggaTime = gga.utcTime
        val rmcTime = rmc.utcTime
        if (!ggaTime.isNullOrBlank() && !rmcTime.isNullOrBlank()) {
            return ggaTime.take(6) == rmcTime.take(6)
        }
        return kotlin.math.abs(gga.receivedElapsedMs - rmc.receivedElapsedMs) <= maxDeltaMs
    }

    fun coordinatesInRange(latitude: Double, longitude: Double): Boolean {
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        return latitude in -90.0..90.0 && longitude in -180.0..180.0
    }

    fun observationWallMs(utcDate: String?, utcTime: String?, fallbackWallMs: Long): Long {
        if (utcDate.isNullOrBlank() || utcTime.isNullOrBlank() || utcDate.length < 6 || utcTime.length < 6) {
            return fallbackWallMs
        }
        return try {
            val day = utcDate.substring(0, 2).toInt()
            val month = utcDate.substring(2, 4).toInt()
            val year = 2000 + utcDate.substring(4, 6).toInt()
            val hour = utcTime.substring(0, 2).toInt()
            val minute = utcTime.substring(2, 4).toInt()
            val second = utcTime.substring(4, 6).toInt()
            val millis = utcTime.substringAfter('.', "0").padEnd(3, '0').take(3).toInt()
            val calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
            calendar.set(year, month - 1, day, hour, minute, second)
            calendar.set(java.util.Calendar.MILLISECOND, millis)
            calendar.timeInMillis
        } catch (_: Exception) {
            fallbackWallMs
        }
    }

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lon2 - lon1)
        val a = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
