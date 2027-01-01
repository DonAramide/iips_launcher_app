package com.iips.launcher.location

import android.os.SystemClock
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class NmeaLocationEngine(
    private val platform: GnssPlatform,
    private val config: NmeaAcquisitionConfig = NmeaAcquisitionConfig(),
    private val elapsedClock: () -> Long = { SystemClock.elapsedRealtime() },
    private val wallClock: () -> Long = { System.currentTimeMillis() },
) : GnssPlatformListener {
    private val started = AtomicBoolean(false)
    private val parser = NmeaSentenceParser()
    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<(NmeaLocationSnapshot) -> Unit>()

    private var lastGga: GgaObservation? = null
    private var lastRmc: RmcObservation? = null
    private var lastGll: GllObservation? = null
    private var lastGsa: GsaObservation? = null
    private var lastGsv: GsvObservation? = null
    private var lastVtg: VtgObservation? = null
    private var lastGps: PlatformLocation? = null
    private var lastNetwork: PlatformLocation? = null
    private var lastValid: ValidatedFix? = null
    private var lastValidSource: LocationSource = LocationSource.NONE
    private var lastValidProvider: String? = null
    private var lastValidAccuracy: Float? = null
    private var lastValidMock: Boolean? = null
    private var lastSentenceKey: String? = null
    private var satellitesInView: Int? = null
    private var satellitesInUse: Int? = null
    private var nmeaRegistered = false
    private var nmeaListenerRegistrationResult = "NOT_ATTEMPTED"
    private var hardwareError: String? = null
    private var timedOut = false
    private var startedElapsedMs = 0L
    private var firstFixElapsedMs: Long? = null
    private var listenerRegistrationTimestamp: Long? = null
    private var firstNmeaCallbackTimestamp: Long? = null
    private var lastNmeaCallbackTimestamp: Long? = null
    private var satelliteCn0DbHz: List<Float> = emptyList()
    private var firstRawLatitude: Double? = null
    private var firstRawLongitude: Double? = null
    private var lastRawLatitude: Double? = null
    private var lastRawLongitude: Double? = null
    private val gsvSnrByTalker = linkedMapOf<String, List<Float>>()
    private val totalSentences = AtomicLong(0)
    private val validSentences = AtomicLong(0)
    private val invalidSentences = AtomicLong(0)
    private val nmeaCallbackCount = AtomicLong(0)
    private val nativeLocationCallbackCount = AtomicLong(0)
    private val gnssStatusCallbackCount = AtomicLong(0)
    private val ggaMessageCount = AtomicLong(0)
    private val rmcMessageCount = AtomicLong(0)
    private val gsaMessageCount = AtomicLong(0)
    private val gsvMessageCount = AtomicLong(0)
    private val rawCoordinateChangeCount = AtomicLong(0)
    private val sanitizedNmea = ArrayDeque<String>()

    fun addListener(listener: (NmeaLocationSnapshot) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (NmeaLocationSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        startedElapsedMs = elapsedClock()
        timedOut = false
        hardwareError = null
        when {
            !platform.hasFineLocationPermission() -> {
                started.set(false)
                publish()
                return
            }
            !platform.hasGpsProvider() -> {
                started.set(false)
                publish()
                return
            }
            !platform.isGpsEnabled() -> {
                // Still register so recovery can occur when GPS is turned back on.
            }
        }
        try {
            platform.start(this, config.gpsIntervalMs)
            listenerRegistrationTimestamp = wallClock()
            if (nmeaListenerRegistrationResult == "NOT_ATTEMPTED") {
                nmeaRegistered = true
                nmeaListenerRegistrationResult = "REGISTERED"
            }
        } catch (e: Exception) {
            hardwareError = e.message ?: "start failed"
            started.set(false)
            nmeaRegistered = false
            nmeaListenerRegistrationResult = "FAILED"
        }
        publish()
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) {
            platform.stop()
            nmeaRegistered = false
            return
        }
        platform.stop()
        nmeaRegistered = false
        publish()
    }

    fun restart() {
        stop()
        parser.reset()
        start()
    }

    fun snapshot(): NmeaLocationSnapshot = synchronized(lock) { buildSnapshot() }

    fun sanitizedNmeaDiagnostics(): List<String> = synchronized(lock) { sanitizedNmea.toList() }

    fun operationalFix(): NmeaLocationSnapshot? {
        val snap = snapshot()
        return snap.takeIf { it.isValid && it.eligibleForGeofence }
    }

    fun diagnosticLastKnown(): PlatformLocation? =
        platform.lastKnownGps() ?: platform.lastKnownNetwork()

    override fun onGpsLocation(location: PlatformLocation) {
        nativeLocationCallbackCount.incrementAndGet()
        synchronized(lock) {
            lastGps = location
            if (isUsableAndroidFix(location)) {
                rememberAndroid(location, LocationSource.ANDROID_GPS)
            }
        }
        publish()
    }

    override fun onNetworkLocation(location: PlatformLocation) {
        synchronized(lock) {
            lastNetwork = location
            if (config.allowNetworkFallback && isUsableAndroidFix(location) && lastValidSource != LocationSource.ANDROID_GPS && lastValidSource != LocationSource.NMEA) {
                rememberAndroid(location, LocationSource.ANDROID_NETWORK)
            }
        }
        publish()
    }

    override fun onNmea(message: String, timestampMs: Long) {
        val nowElapsed = elapsedClock()
        val nowWall = if (timestampMs > 0L) timestampMs else wallClock()
        nmeaCallbackCount.incrementAndGet()
        if (firstNmeaCallbackTimestamp == null) firstNmeaCallbackTimestamp = nowWall
        lastNmeaCallbackTimestamp = nowWall
        val sentences = parser.ingest(message, nowElapsed, nowWall)
        synchronized(lock) {
            for (sentence in sentences) {
                handleSentence(sentence)
            }
        }
        publish()
    }

    override fun onSatelliteStatus(inView: Int, inUse: Int, cn0DbHz: List<Float>) {
        gnssStatusCallbackCount.incrementAndGet()
        synchronized(lock) {
            satellitesInView = inView
            satellitesInUse = inUse
            satelliteCn0DbHz = cn0DbHz
        }
        publish()
    }

    override fun onProviderEnabled(provider: String) {
        if (provider == "gps" && started.get()) {
            try {
                platform.start(this, config.gpsIntervalMs)
                hardwareError = null
                if (nmeaListenerRegistrationResult == "NOT_ATTEMPTED") {
                    nmeaRegistered = true
                    nmeaListenerRegistrationResult = "REGISTERED"
                }
            } catch (e: Exception) {
                hardwareError = e.message
                nmeaListenerRegistrationResult = "FAILED"
            }
        }
        publish()
    }

    override fun onProviderDisabled(provider: String) {
        publish()
    }

    override fun onHardwareError(message: String) {
        hardwareError = message
        publish()
    }

    override fun onNmeaListenerRegistered(registered: Boolean) {
        nmeaRegistered = registered
        nmeaListenerRegistrationResult = if (registered) "REGISTERED" else "FAILED"
        publish()
    }

    fun markTimeout() {
        timedOut = true
        publish()
    }

    private fun handleSentence(sentence: ParsedNmeaSentence) {
        totalSentences.incrementAndGet()
        val key = sentence.raw
        if (key == lastSentenceKey) {
            return
        }
        lastSentenceKey = key
        rememberSanitized(sentence.raw)
        if (!sentence.checksumValid || !NmeaSentenceParser.isSupportedType(sentence.type)) {
            invalidSentences.incrementAndGet()
            if (config.logRawNmea) {
                Log.d(TAG, "Rejected NMEA type=${sentence.type} checksum=${sentence.checksumValid}")
            }
            return
        }
        validSentences.incrementAndGet()
        when (sentence.type) {
            "GGA" -> parser.parseGga(sentence)?.let {
                lastGga = it
                ggaMessageCount.incrementAndGet()
                rememberRawCoordinates(it.latitude, it.longitude)
            }
            "RMC" -> parser.parseRmc(sentence)?.let {
                lastRmc = it
                rmcMessageCount.incrementAndGet()
                rememberRawCoordinates(it.latitude, it.longitude)
            }
            "GLL" -> parser.parseGll(sentence)?.let { lastGll = it }
            "GSA" -> parser.parseGsa(sentence)?.let {
                lastGsa = it
                gsaMessageCount.incrementAndGet()
            }
            "GSV" -> parser.parseGsv(sentence)?.let {
                lastGsv = it
                gsvMessageCount.incrementAndGet()
                gsvSnrByTalker[it.talker ?: sentence.talker] = it.snrDbHz
                if (satellitesInView == null) satellitesInView = it.satellitesInView
            }
            "VTG" -> parser.parseVtg(sentence)?.let { lastVtg = it }
        }
        maybeAcceptNmeaFix()
    }

    private fun rememberRawCoordinates(latitude: Double?, longitude: Double?) {
        if (latitude == null || longitude == null) return
        if (firstRawLatitude == null || firstRawLongitude == null) {
            firstRawLatitude = latitude
            firstRawLongitude = longitude
        } else if (lastRawLatitude != null && lastRawLongitude != null &&
            (latitude != lastRawLatitude || longitude != lastRawLongitude)
        ) {
            rawCoordinateChangeCount.incrementAndGet()
        }
        lastRawLatitude = latitude
        lastRawLongitude = longitude
    }

    private fun maybeAcceptNmeaFix() {
        val now = elapsedClock()
        val gga = lastGga
        val rmc = lastRmc
        val ggaFix = gga?.let { NmeaFixValidator.validateGga(it, now, config.freshnessThresholdMs) }
        val rmcFix = rmc?.let { NmeaFixValidator.validateRmc(it, now, config.freshnessThresholdMs) }
        val chosen = when {
            ggaFix != null && rmcFix != null && NmeaFixValidator.sameEpoch(gga, rmc) -> {
                if (!NmeaFixValidator.consistent(ggaFix, rmcFix, config.ggaRmcMaxDistanceMeters)) {
                    null
                } else {
                    ggaFix.copy(
                        speedMetersPerSecond = rmcFix.speedMetersPerSecond ?: lastVtg?.speedMetersPerSecond,
                        bearingDegrees = rmcFix.bearingDegrees ?: lastVtg?.bearingDegrees,
                        satellitesInView = lastGsv?.satellitesInView ?: satellitesInView,
                        hdop = ggaFix.hdop ?: lastGsa?.hdop,
                    )
                }
            }
            ggaFix != null -> ggaFix.copy(
                speedMetersPerSecond = lastVtg?.speedMetersPerSecond,
                bearingDegrees = lastVtg?.bearingDegrees,
                satellitesInView = lastGsv?.satellitesInView ?: satellitesInView,
            )
            rmcFix != null -> rmcFix.copy(
                satellitesInView = lastGsv?.satellitesInView ?: satellitesInView,
                hdop = lastGsa?.hdop,
            )
            else -> null
        } ?: return

        if (!config.nmeaFirst && lastValidSource == LocationSource.ANDROID_GPS && lastGps != null &&
            NmeaFixValidator.isFresh(lastGps!!.elapsedRealtimeMs, now, config.freshnessThresholdMs)
        ) {
            return
        }
        lastValid = chosen
        lastValidSource = LocationSource.NMEA
        lastValidProvider = "gps"
        lastValidAccuracy = correlatedAccuracy(chosen)
        lastValidMock = lastGps?.isMock
        if (firstFixElapsedMs == null) firstFixElapsedMs = now
        if (config.logPreciseLocation) {
            Log.i(TAG, "NMEA fix acquired quality=${chosen.fixQuality}")
        }
    }

    private fun rememberAndroid(location: PlatformLocation, source: LocationSource) {
        if (config.nmeaFirst && lastValidSource == LocationSource.NMEA && lastValid != null &&
            NmeaFixValidator.isFresh(lastValid!!.observationElapsedMs, elapsedClock(), config.freshnessThresholdMs)
        ) {
            return
        }
        lastValid = ValidatedFix(
            latitude = location.latitude,
            longitude = location.longitude,
            altitudeMeters = location.altitudeMeters,
            speedMetersPerSecond = location.speedMetersPerSecond,
            bearingDegrees = location.bearingDegrees,
            satellitesInUse = satellitesInUse,
            satellitesInView = satellitesInView,
            fixQuality = lastGga?.fixQuality,
            hdop = lastGga?.hdop ?: lastGsa?.hdop,
            observationWallMs = location.timeMs,
            observationElapsedMs = location.elapsedRealtimeMs,
            sourceSentence = source.name,
        )
        lastValidSource = source
        lastValidProvider = location.provider
        lastValidAccuracy = location.accuracyMeters
        lastValidMock = location.isMock
        if (firstFixElapsedMs == null) firstFixElapsedMs = elapsedClock()
    }

    private fun correlatedAccuracy(fix: ValidatedFix): Float? {
        val gps = lastGps ?: return null
        val accuracy = gps.accuracyMeters ?: return null
        if (!NmeaFixValidator.isFresh(gps.elapsedRealtimeMs, elapsedClock(), config.freshnessThresholdMs)) return null
        val distance = NmeaFixValidator.distanceMeters(fix.latitude, fix.longitude, gps.latitude, gps.longitude)
        return if (distance <= config.ggaRmcMaxDistanceMeters) accuracy else null
    }

    private fun isUsableAndroidFix(location: PlatformLocation): Boolean {
        if (!NmeaFixValidator.coordinatesInRange(location.latitude, location.longitude)) return false
        return NmeaFixValidator.isFresh(location.elapsedRealtimeMs, elapsedClock(), config.freshnessThresholdMs)
    }

    private fun rememberSanitized(raw: String) {
        if (sanitizedNmea.size >= 40) sanitizedNmea.removeFirst()
        sanitizedNmea.addLast(NmeaSentenceParser.sanitize(raw))
    }

    private fun publish() {
        val snap = snapshot()
        listeners.forEach { listener ->
            try {
                listener(snap)
            } catch (_: Exception) {
            }
        }
    }

    private fun buildSnapshot(): NmeaLocationSnapshot {
        val now = elapsedClock()
        val permission = platform.hasFineLocationPermission()
        val gpsAvailable = platform.hasGpsProvider()
        val gpsEnabled = platform.isGpsEnabled()
        val valid = lastValid
        val age = valid?.let { (now - it.observationElapsedMs).coerceAtLeast(0L) }
        val fresh = valid != null && age != null && age <= config.freshnessThresholdMs
        val stale = valid != null && age != null && age > config.freshnessThresholdMs
        val nmeaActive = totalSentences.get() > 0
        val accuracy = lastValidAccuracy
        val state = when {
            !permission -> GpsAcquisitionState.GPS_PERMISSION_DENIED
            !gpsAvailable -> GpsAcquisitionState.GPS_UNAVAILABLE
            hardwareError != null && hardwareError != "permission" -> GpsAcquisitionState.GPS_HARDWARE_ERROR
            !gpsEnabled -> GpsAcquisitionState.GPS_DISABLED
            timedOut && !fresh -> GpsAcquisitionState.GPS_TIMEOUT
            fresh && accuracy != null && accuracy > config.lowAccuracyThresholdMeters -> GpsAcquisitionState.GPS_LOW_ACCURACY
            fresh && accuracy == null -> GpsAcquisitionState.GPS_ACCURACY_UNKNOWN
            fresh -> GpsAcquisitionState.GPS_FIX_ACQUIRED
            stale -> GpsAcquisitionState.GPS_FIX_STALE
            nmeaActive && lastGga?.fixQuality == 0 -> GpsAcquisitionState.NMEA_ACTIVE_NO_FIX
            nmeaActive -> GpsAcquisitionState.NMEA_STREAM_ACTIVE
            started.get() && now - startedElapsedMs < 2_000L -> GpsAcquisitionState.GPS_INITIALIZING
            started.get() -> GpsAcquisitionState.GPS_SEARCHING
            else -> GpsAcquisitionState.GPS_SEARCHING
        }
        val publishCoords = fresh
        return NmeaLocationSnapshot(
            status = state,
            source = if (publishCoords) lastValidSource else LocationSource.NONE,
            provider = if (publishCoords) lastValidProvider else null,
            latitude = if (publishCoords) valid?.latitude else null,
            longitude = if (publishCoords) valid?.longitude else null,
            altitudeMeters = if (publishCoords) valid?.altitudeMeters else null,
            horizontalAccuracyMeters = if (publishCoords) accuracy else null,
            speedMetersPerSecond = if (publishCoords) valid?.speedMetersPerSecond else null,
            bearingDegrees = if (publishCoords) valid?.bearingDegrees else null,
            satellitesInUse = valid?.satellitesInUse ?: lastGga?.satellitesInUse ?: lastGsa?.satellitesInUse ?: satellitesInUse,
            satellitesInView = lastGsv?.satellitesInView ?: satellitesInView,
            fixQuality = lastGga?.fixQuality,
            hdop = lastGga?.hdop ?: lastGsa?.hdop,
            timestamp = if (publishCoords) valid?.observationWallMs else lastGga?.receivedWallMs,
            ageMs = age,
            isValid = publishCoords,
            isMock = if (publishCoords) lastValidMock else null,
            androidApiLevel = platform.androidApiLevel,
            nmeaListenerRegistered = nmeaRegistered,
            totalNmeaSentences = totalSentences.get(),
            validNmeaSentences = validSentences.get(),
            invalidNmeaSentences = invalidSentences.get(),
            timeToFirstFixMs = firstFixElapsedMs?.let { it - startedElapsedMs },
            lastValidFixTimestamp = valid?.observationWallMs,
            gpsProviderAvailable = gpsAvailable,
            gpsEnabled = gpsEnabled,
            permissionGranted = permission,
            eligibleForGeofence = publishCoords && state != GpsAcquisitionState.GPS_LOW_ACCURACY,
            diagnosticOnly = true,
            rawNmeaLatitude = lastGga?.latitude ?: lastRmc?.latitude,
            rawNmeaLongitude = lastGga?.longitude ?: lastRmc?.longitude,
            rmcStatus = lastRmc?.status,
            coordinateValidity = when {
                publishCoords -> "VALID_FIX"
                lastGga?.fixQuality == 0 || lastRmc?.status.equals("V", true) -> "GNSS_NO_FIX"
                nmeaCallbackCount.get() == 0L -> "NMEA_NOT_RECEIVED"
                else -> "GNSS_NO_FIX"
            },
            nmeaCallbackCount = nmeaCallbackCount.get(),
            firstNmeaCallbackTimestamp = firstNmeaCallbackTimestamp,
            lastNmeaCallbackTimestamp = lastNmeaCallbackTimestamp,
            nativeLocationCallbackCount = nativeLocationCallbackCount.get(),
            gnssStatusCallbackCount = gnssStatusCallbackCount.get(),
            satelliteCn0DbHz = measuredCn0(),
            listenerRegistrationTimestamp = listenerRegistrationTimestamp,
            nmeaListenerRegistrationResult = nmeaListenerRegistrationResult,
            ggaMessageCount = ggaMessageCount.get(),
            rmcMessageCount = rmcMessageCount.get(),
            gsaMessageCount = gsaMessageCount.get(),
            gsvMessageCount = gsvMessageCount.get(),
            acquisitionDurationMs = if (startedElapsedMs > 0L) (now - startedElapsedMs).coerceAtLeast(0L) else null,
            diagnosticStates = diagnosticStates(publishCoords),
            rawCoordinateChangeCount = rawCoordinateChangeCount.get(),
        )
    }

    private fun measuredCn0(): List<Float> {
        if (satelliteCn0DbHz.any { it > 0f }) return satelliteCn0DbHz
        val gsv = gsvSnrByTalker.values.flatten()
        return if (gsv.isNotEmpty()) gsv else satelliteCn0DbHz
    }

    private fun diagnosticStates(validFix: Boolean): List<String> {
        val states = mutableListOf<String>()
        if (nmeaCallbackCount.get() == 0L) {
            states.add(GnssDiagnosticState.NMEA_CALLBACK_NOT_RECEIVED.name)
        } else {
            states.add(GnssDiagnosticState.NMEA_CALLBACK_ACTIVE.name)
        }
        val rawLat = lastGga?.latitude ?: lastRmc?.latitude
        val rawLng = lastGga?.longitude ?: lastRmc?.longitude
        val invalidFix = lastGga?.fixQuality == 0 || lastRmc?.status.equals("V", true)
        if (rawLat != null && rawLng != null && invalidFix && rawCoordinateChangeCount.get() == 0L) {
            states.add(GnssDiagnosticState.GNSS_CACHED_POSITION_SUSPECTED.name)
        }
        val cn0 = measuredCn0()
        val measuredSignal = cn0.any { it > 0f }
        val used = lastGga?.satellitesInUse ?: lastGsa?.satellitesInUse ?: satellitesInUse ?: 0
        if (!measuredSignal && (gsvMessageCount.get() > 0L || (satellitesInView ?: 0) > 0 || used == 0 && nmeaCallbackCount.get() > 0L)) {
            states.add(GnssDiagnosticState.GNSS_NO_MEASURED_SIGNAL.name)
        }
        if (measuredSignal) {
            states.add(GnssDiagnosticState.GNSS_SIGNAL_ACQUIRED.name)
            if (!validFix) states.add(GnssDiagnosticState.GNSS_FIX_PENDING.name)
        }
        if (validFix) {
            states.add(GnssDiagnosticState.GNSS_VALID_FIX_ACQUIRED.name)
        }
        return states
    }

    companion object {
        private const val TAG = "NmeaLocationEngine"
    }
}
