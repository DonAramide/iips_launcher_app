package com.iips.launcher.location

interface GnssPlatform {
    val androidApiLevel: Int
    fun hasFineLocationPermission(): Boolean
    fun hasGpsProvider(): Boolean
    fun isGpsEnabled(): Boolean
    fun hasNetworkProvider(): Boolean
    fun isNetworkEnabled(): Boolean
    fun start(
        listener: GnssPlatformListener,
        gpsIntervalMs: Long,
    )
    fun stop()
    fun lastKnownGps(): PlatformLocation?
    fun lastKnownNetwork(): PlatformLocation?
}

interface GnssPlatformListener {
    fun onGpsLocation(location: PlatformLocation)
    fun onNetworkLocation(location: PlatformLocation)
    fun onNmea(message: String, timestampMs: Long)
    fun onSatelliteStatus(inView: Int, inUse: Int, cn0DbHz: List<Float> = emptyList())
    fun onProviderEnabled(provider: String)
    fun onProviderDisabled(provider: String)
    fun onHardwareError(message: String)
    fun onNmeaListenerRegistered(registered: Boolean) {}
}

data class PlatformLocation(
    val provider: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double?,
    val accuracyMeters: Float?,
    val speedMetersPerSecond: Float?,
    val bearingDegrees: Float?,
    val timeMs: Long,
    val elapsedRealtimeMs: Long,
    val isMock: Boolean?,
)
