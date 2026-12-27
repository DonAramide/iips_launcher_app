package com.iips.launcher.location

enum class GpsAcquisitionState {
    GPS_UNAVAILABLE,
    GPS_DISABLED,
    GPS_PERMISSION_DENIED,
    GPS_INITIALIZING,
    GPS_SEARCHING,
    NMEA_STREAM_ACTIVE,
    NMEA_ACTIVE_NO_FIX,
    GPS_FIX_ACQUIRED,
    GPS_FIX_STALE,
    GPS_LOW_ACCURACY,
    GPS_ACCURACY_UNKNOWN,
    GPS_TIMEOUT,
    GPS_HARDWARE_ERROR,
}

enum class LocationSource {
    ANDROID_GPS,
    NMEA,
    ANDROID_NETWORK,
    LAST_KNOWN_DIAGNOSTIC,
    NONE,
}

/**
 * LAB diagnostic states. These never override [GpsAcquisitionState]
 * or the operational validity / geofence eligibility engine.
 */
enum class GnssDiagnosticState {
    NMEA_CALLBACK_NOT_RECEIVED,
    NMEA_CALLBACK_ACTIVE,
    GNSS_CACHED_POSITION_SUSPECTED,
    GNSS_NO_MEASURED_SIGNAL,
    GNSS_SIGNAL_ACQUIRED,
    GNSS_FIX_PENDING,
    GNSS_VALID_FIX_ACQUIRED,
}

data class NmeaAcquisitionConfig(
    val acquisitionTimeoutMs: Long = 20_000L,
    val freshnessThresholdMs: Long = 15_000L,
    val staleAfterMs: Long = 120_000L,
    val gpsIntervalMs: Long = 1_000L,
    val nmeaFirst: Boolean = false,
    val allowNetworkFallback: Boolean = true,
    val allowLastKnownForOperations: Boolean = false,
    val lowAccuracyThresholdMeters: Float = 100f,
    val ggaRmcMaxDistanceMeters: Double = 50.0,
    val logRawNmea: Boolean = false,
    val logPreciseLocation: Boolean = false,
)

data class NmeaLocationSnapshot(
    val status: GpsAcquisitionState,
    val source: LocationSource,
    val provider: String?,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Double?,
    val horizontalAccuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val satellitesInUse: Int?,
    val satellitesInView: Int?,
    val fixQuality: Int?,
    val hdop: Double?,
    val timestamp: Long?,
    val ageMs: Long?,
    val isValid: Boolean,
    val isMock: Boolean?,
    val androidApiLevel: Int,
    val nmeaListenerRegistered: Boolean = false,
    val totalNmeaSentences: Long = 0,
    val validNmeaSentences: Long = 0,
    val invalidNmeaSentences: Long = 0,
    val timeToFirstFixMs: Long? = null,
    val lastValidFixTimestamp: Long? = null,
    val gpsProviderAvailable: Boolean = false,
    val gpsEnabled: Boolean = false,
    val permissionGranted: Boolean = false,
    val eligibleForGeofence: Boolean = false,
    val diagnosticOnly: Boolean = true,
    val rawNmeaLatitude: Double? = null,
    val rawNmeaLongitude: Double? = null,
    val rmcStatus: String? = null,
    val coordinateValidity: String = "GNSS_NO_FIX",
    val nmeaCallbackCount: Long = 0,
    val firstNmeaCallbackTimestamp: Long? = null,
    val lastNmeaCallbackTimestamp: Long? = null,
    val nativeLocationCallbackCount: Long = 0,
    val gnssStatusCallbackCount: Long = 0,
    val satelliteCn0DbHz: List<Float> = emptyList(),
    val listenerRegistrationTimestamp: Long? = null,
    val nmeaListenerRegistrationResult: String = "NOT_ATTEMPTED",
    val ggaMessageCount: Long = 0,
    val rmcMessageCount: Long = 0,
    val gsaMessageCount: Long = 0,
    val gsvMessageCount: Long = 0,
    val acquisitionDurationMs: Long? = null,
    val diagnosticStates: List<String> = emptyList(),
    val rawCoordinateChangeCount: Long = 0,
) {
    fun toDiagnosticMap(): Map<String, Any?> = linkedMapOf(
        "status" to status.name,
        "source" to source.name,
        "provider" to provider,
        "latitude" to latitude,
        "longitude" to longitude,
        "altitudeMeters" to altitudeMeters,
        "horizontalAccuracyMeters" to horizontalAccuracyMeters,
        "speedMetersPerSecond" to speedMetersPerSecond,
        "bearingDegrees" to bearingDegrees,
        "satellitesInUse" to satellitesInUse,
        "satellitesInView" to satellitesInView,
        "fixQuality" to fixQuality,
        "hdop" to hdop,
        "timestamp" to timestamp,
        "ageMs" to ageMs,
        "isValid" to isValid,
        "isMock" to isMock,
        "androidApiLevel" to androidApiLevel,
        "eligibleForGeofence" to eligibleForGeofence,
        "diagnosticOnly" to diagnosticOnly,
        "rawNmeaLatitude" to rawNmeaLatitude,
        "rawNmeaLongitude" to rawNmeaLongitude,
        "validatedLatitude" to latitude,
        "validatedLongitude" to longitude,
        "rmcStatus" to rmcStatus,
        "coordinateValidity" to coordinateValidity,
        "nmeaCallbackCount" to nmeaCallbackCount,
        "nativeLocationCallbackCount" to nativeLocationCallbackCount,
        "gnssStatusCallbackCount" to gnssStatusCallbackCount,
        "nmeaListenerRegistrationResult" to nmeaListenerRegistrationResult,
        "ggaMessageCount" to ggaMessageCount,
        "rmcMessageCount" to rmcMessageCount,
        "gsaMessageCount" to gsaMessageCount,
        "gsvMessageCount" to gsvMessageCount,
        "acquisitionDurationMs" to acquisitionDurationMs,
        "timeToFirstFixMs" to timeToFirstFixMs,
        "diagnosticStates" to diagnosticStates,
        "rawCoordinateChangeCount" to rawCoordinateChangeCount,
        "operationallyEligible" to eligibleForGeofence,
        "reason" to coordinateValidity,
    )
}

data class ParsedNmeaSentence(
    val raw: String,
    val talker: String,
    val type: String,
    val fields: List<String>,
    val checksumValid: Boolean,
    val receivedElapsedMs: Long,
    val receivedWallMs: Long,
)

data class GgaObservation(
    val utcTime: String?,
    val latitude: Double?,
    val longitude: Double?,
    val fixQuality: Int?,
    val satellitesInUse: Int?,
    val hdop: Double?,
    val altitudeMeters: Double?,
    val receivedElapsedMs: Long,
    val receivedWallMs: Long,
)

data class RmcObservation(
    val utcTime: String?,
    val utcDate: String?,
    val status: String?,
    val latitude: Double?,
    val longitude: Double?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val mode: String?,
    val receivedElapsedMs: Long,
    val receivedWallMs: Long,
)

data class GllObservation(
    val utcTime: String?,
    val status: String?,
    val latitude: Double?,
    val longitude: Double?,
    val mode: String?,
    val receivedElapsedMs: Long,
    val receivedWallMs: Long,
)

data class GsaObservation(
    val fixType: Int?,
    val hdop: Double?,
    val satellitesInUse: Int?,
    val receivedElapsedMs: Long,
)

data class GsvObservation(
    val satellitesInView: Int?,
    val receivedElapsedMs: Long,
    val talker: String? = null,
    val snrDbHz: List<Float> = emptyList(),
)

data class VtgObservation(
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val mode: String?,
    val receivedElapsedMs: Long,
)
