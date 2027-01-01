package com.iips.launcher.location

internal fun nmea(body: String): String {
    val checksum = NmeaSentenceParser.xorChecksum(body)
    return "$$body*$checksum"
}

internal class FakeGnssPlatform : GnssPlatform {
    override var androidApiLevel: Int = 27
    var permissionGranted: Boolean = true
    var gpsPresent: Boolean = true
    var gpsEnabled: Boolean = true
    var networkPresent: Boolean = true
    var networkEnabled: Boolean = true
    var startCount: Int = 0
    var stopCount: Int = 0
    var listener: GnssPlatformListener? = null
    var gpsLastKnown: PlatformLocation? = null
    var networkLastKnown: PlatformLocation? = null
    var failOnStart: Boolean = false

    override fun hasFineLocationPermission(): Boolean = permissionGranted
    override fun hasGpsProvider(): Boolean = gpsPresent
    override fun isGpsEnabled(): Boolean = gpsEnabled
    override fun hasNetworkProvider(): Boolean = networkPresent
    override fun isNetworkEnabled(): Boolean = networkEnabled

    override fun start(listener: GnssPlatformListener, gpsIntervalMs: Long) {
        if (failOnStart) throw IllegalStateException("gps hardware")
        startCount++
        this.listener = listener
        listener.onNmeaListenerRegistered(true)
    }

    override fun stop() {
        stopCount++
        listener = null
    }

    override fun lastKnownGps(): PlatformLocation? = gpsLastKnown
    override fun lastKnownNetwork(): PlatformLocation? = networkLastKnown

    fun emitNmea(sentence: String, timestampMs: Long = 1_000L) {
        listener?.onNmea(sentence, timestampMs)
    }
}
