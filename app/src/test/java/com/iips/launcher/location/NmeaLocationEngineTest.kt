package com.iips.launcher.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class NmeaLocationEngineTest {
    private var elapsed = 1_000L
    private var wall = 1_798_342_200_000L

    private fun engine(
        platform: FakeGnssPlatform,
        config: NmeaAcquisitionConfig = NmeaAcquisitionConfig(nmeaFirst = true),
    ) = NmeaLocationEngine(
        platform = platform,
        config = config,
        elapsedClock = { elapsed },
        wallClock = { wall },
    )

    @Test
    fun acquiresFixFromValidGgaAndRmc() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.emitNmea(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"))
        platform.emitNmea(nmea("GNRMC,092750.000,A,0637.1234,N,00330.5678,E,0.0,0.0,271226,,,A"))
        val snap = engine.snapshot()
        assertTrue(snap.isValid)
        assertEquals(LocationSource.NMEA, snap.source)
        assertEquals(6.6187233333, snap.latitude!!, 1e-9)
        assertEquals(3.5094633333, snap.longitude!!, 1e-9)
        assertNull(snap.horizontalAccuracyMeters)
        assertEquals(GpsAcquisitionState.GPS_ACCURACY_UNKNOWN, snap.status)
        assertTrue(snap.eligibleForGeofence)
    }

    @Test
    fun doesNotPublishMp45pNoFixSentences() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.emitNmea("\$GNGGA,035723.992,0637.4898,N,00328.7256,E,0,0,,-20.7,M,20.7,M,,*42")
        platform.emitNmea("\$GNRMC,035723.992,V,0637.4898,N,00328.7256,E,0.000,0.00,271226,,,N*58")
        val snap = engine.snapshot()
        assertFalse(snap.isValid)
        assertNull(snap.latitude)
        assertEquals(GpsAcquisitionState.NMEA_ACTIVE_NO_FIX, snap.status)
        assertEquals(0, snap.fixQuality)
        assertEquals("V", snap.rmcStatus)
        assertEquals("GNSS_NO_FIX", snap.coordinateValidity)
        assertEquals(6.62483, snap.rawNmeaLatitude!!, 1e-5)
        assertEquals(3.47876, snap.rawNmeaLongitude!!, 1e-5)
        assertNull(snap.latitude)
        assertNull(snap.longitude)
        assertFalse(snap.eligibleForGeofence)
        assertTrue(snap.nmeaCallbackCount >= 2)
        assertTrue(snap.diagnosticStates.contains("NMEA_CALLBACK_ACTIVE"))
        assertTrue(snap.diagnosticStates.contains("GNSS_CACHED_POSITION_SUSPECTED"))
        assertTrue(snap.diagnosticStates.contains("GNSS_NO_MEASURED_SIGNAL"))
        assertFalse(snap.diagnosticStates.contains("GNSS_VALID_FIX_ACQUIRED"))
        assertEquals("REGISTERED", snap.nmeaListenerRegistrationResult)
        assertEquals(1, snap.ggaMessageCount)
        assertEquals(1, snap.rmcMessageCount)
    }

    @Test
    fun diagnosticStatesDoNotOverrideValidityEngine() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.emitNmea(nmea("GPGSV,1,1,04,20,64,065,,12,62,268,,15,60,352,,13,52,264,"))
        platform.emitNmea("\$GNGGA,035723.992,0637.4898,N,00328.7256,E,0,0,,-20.7,M,20.7,M,,*42")
        platform.emitNmea("\$GNRMC,035723.992,V,0637.4898,N,00328.7256,E,0.000,0.00,271226,,,N*58")
        val snap = engine.snapshot()
        assertFalse(snap.isValid)
        assertNull(snap.latitude)
        assertFalse(snap.eligibleForGeofence)
        assertEquals(GpsAcquisitionState.NMEA_ACTIVE_NO_FIX, snap.status)
        assertTrue(snap.gsvMessageCount >= 1)
        assertTrue(snap.satelliteCn0DbHz.isEmpty())
        assertTrue(snap.diagnosticStates.contains("GNSS_NO_MEASURED_SIGNAL"))
    }

    @Test
    fun reportsMissingNmeaCallbacksWithoutPublishingCoordinates() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        val snap = engine.snapshot()
        assertFalse(snap.isValid)
        assertTrue(snap.diagnosticStates.contains("NMEA_CALLBACK_NOT_RECEIVED"))
        assertNull(snap.latitude)
    }

    @Test
    fun validFixSetsDiagnosticAcquiredWithoutChangingOperationalRules() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.emitNmea(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"))
        platform.emitNmea(nmea("GNRMC,092750.000,A,0637.1234,N,00330.5678,E,0.0,0.0,271226,,,A"))
        val snap = engine.snapshot()
        assertTrue(snap.isValid)
        assertTrue(snap.eligibleForGeofence)
        assertTrue(snap.diagnosticStates.contains("GNSS_VALID_FIX_ACQUIRED"))
        assertFalse(snap.diagnosticStates.contains("GNSS_CACHED_POSITION_SUSPECTED"))
    }

    @Test
    fun reportsPermissionDeniedAndGpsDisabled() {
        val denied = FakeGnssPlatform().apply { permissionGranted = false }
        val deniedEngine = engine(denied)
        deniedEngine.start()
        assertEquals(GpsAcquisitionState.GPS_PERMISSION_DENIED, deniedEngine.snapshot().status)

        val disabled = FakeGnssPlatform().apply { gpsEnabled = false }
        val disabledEngine = engine(disabled)
        disabledEngine.start()
        assertEquals(GpsAcquisitionState.GPS_DISABLED, disabledEngine.snapshot().status)
    }

    @Test
    fun reportsTimeoutWhenNoFixArrives() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        engine.markTimeout()
        assertEquals(GpsAcquisitionState.GPS_TIMEOUT, engine.snapshot().status)
        assertFalse(engine.snapshot().isValid)
    }

    @Test
    fun startStopRestartDoesNotDuplicateListeners() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        engine.start()
        assertEquals(1, platform.startCount)
        engine.stop()
        assertEquals(1, platform.stopCount)
        engine.restart()
        assertEquals(2, platform.startCount)
        engine.stop()
    }

    @Test
    fun concurrentSnapshotsRemainConsistent() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.emitNmea(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"))
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(20)
        repeat(20) {
            pool.execute {
                engine.snapshot()
                latch.countDown()
            }
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertTrue(engine.snapshot().isValid)
    }

    @Test
    fun recoversAfterGpsProviderInterruption() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.gpsEnabled = false
        platform.listener?.onProviderDisabled("gps")
        assertEquals(GpsAcquisitionState.GPS_DISABLED, engine.snapshot().status)
        platform.gpsEnabled = true
        platform.listener?.onProviderEnabled("gps")
        platform.emitNmea(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"))
        assertTrue(engine.snapshot().isValid)
    }

    @Test
    fun staleFixIsNotOperational() {
        val platform = FakeGnssPlatform()
        val engine = engine(platform)
        engine.start()
        platform.emitNmea(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"))
        assertTrue(engine.snapshot().isValid)
        elapsed = 30_000L
        val snap = engine.snapshot()
        assertFalse(snap.isValid)
        assertEquals(GpsAcquisitionState.GPS_FIX_STALE, snap.status)
        assertNull(engine.operationalFix())
    }

    @Test
    fun lastKnownIsDiagnosticOnly() {
        val platform = FakeGnssPlatform().apply {
            gpsLastKnown = PlatformLocation("gps", 6.6, 3.5, null, 12f, null, null, wall, elapsed, false)
        }
        val engine = engine(platform)
        engine.start()
        assertNull(engine.operationalFix())
        assertEquals(6.6, engine.diagnosticLastKnown()!!.latitude, 0.0)
    }
}
