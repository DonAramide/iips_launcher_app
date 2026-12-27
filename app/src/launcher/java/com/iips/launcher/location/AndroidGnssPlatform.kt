package com.iips.launcher.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.content.ContextCompat

class AndroidGnssPlatform(
    context: Context,
) : GnssPlatform {
    private val app = context.applicationContext
    private val locationManager = app.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var listener: GnssPlatformListener? = null
    private var started = false

    override val androidApiLevel: Int = Build.VERSION.SDK_INT

    private val gpsListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            listener?.onGpsLocation(location.toPlatform())
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {
            listener?.onProviderEnabled(provider)
        }
        override fun onProviderDisabled(provider: String) {
            listener?.onProviderDisabled(provider)
        }
    }

    private val networkListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            listener?.onNetworkLocation(location.toPlatform())
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {
            listener?.onProviderEnabled(provider)
        }
        override fun onProviderDisabled(provider: String) {
            listener?.onProviderDisabled(provider)
        }
    }

    private val nmeaListener = OnNmeaMessageListener { message, timestamp ->
        if (!message.isNullOrBlank()) listener?.onNmea(message, timestamp)
    }

    @Suppress("DEPRECATION")
    private val legacyNmeaListener = android.location.GpsStatus.NmeaListener { timestamp, nmea ->
        if (!nmea.isNullOrBlank()) listener?.onNmea(nmea, timestamp)
    }

    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            var inUse = 0
            for (i in 0 until status.satelliteCount) {
                if (status.usedInFix(i)) inUse++
            }
            val cn0 = ArrayList<Float>(status.satelliteCount)
            for (i in 0 until status.satelliteCount) {
                cn0.add(status.getCn0DbHz(i))
            }
            listener?.onSatelliteStatus(status.satelliteCount, inUse, cn0)
        }
    }

    override fun hasFineLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    override fun hasGpsProvider(): Boolean =
        try {
            locationManager.allProviders.contains(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            false
        }

    override fun isGpsEnabled(): Boolean =
        try {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            false
        }

    override fun hasNetworkProvider(): Boolean =
        try {
            locationManager.allProviders.contains(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }

    override fun isNetworkEnabled(): Boolean =
        try {
            locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            false
        }

    @Synchronized
    override fun start(listener: GnssPlatformListener, gpsIntervalMs: Long) {
        if (started) return
        if (!hasFineLocationPermission()) {
            listener.onHardwareError("permission")
            return
        }
        this.listener = listener
        val worker = HandlerThread("nmea-location-engine").also { it.start() }
        thread = worker
        handler = Handler(worker.looper)
        val looper = worker.looper
        try {
            if (hasGpsProvider()) {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    gpsIntervalMs,
                    0f,
                    gpsListener,
                    looper,
                )
            }
            if (hasNetworkProvider()) {
                locationManager.requestLocationUpdates(
                    LocationManager.NETWORK_PROVIDER,
                    gpsIntervalMs.coerceAtLeast(5_000L),
                    0f,
                    networkListener,
                    looper,
                )
            }
            var nmeaRegistered = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                nmeaRegistered = locationManager.addNmeaListener(nmeaListener, handler) || nmeaRegistered
                locationManager.registerGnssStatusCallback(gnssCallback, handler)
            }
            @Suppress("DEPRECATION")
            nmeaRegistered = locationManager.addNmeaListener(legacyNmeaListener) || nmeaRegistered
            android.util.Log.i(
                "AndroidGnssPlatform",
                "GPS request registered nmeaListener=$nmeaRegistered sdk=${Build.VERSION.SDK_INT}",
            )
            listener.onNmeaListenerRegistered(nmeaRegistered)
            if (!nmeaRegistered) {
                listener.onHardwareError("nmea listener registration failed")
            }
            started = true
        } catch (e: SecurityException) {
            listener.onHardwareError(e.message ?: "security")
            stop()
        } catch (e: Exception) {
            listener.onHardwareError(e.message ?: "hardware")
            stop()
        }
    }

    @Synchronized
    override fun stop() {
        try {
            locationManager.removeUpdates(gpsListener)
        } catch (_: Exception) {
        }
        try {
            locationManager.removeUpdates(networkListener)
        } catch (_: Exception) {
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                locationManager.removeNmeaListener(nmeaListener)
                locationManager.unregisterGnssStatusCallback(gnssCallback)
            }
            @Suppress("DEPRECATION")
            locationManager.removeNmeaListener(legacyNmeaListener)
        } catch (_: Exception) {
        }
        thread?.quitSafely()
        thread = null
        handler = null
        listener = null
        started = false
    }

    override fun lastKnownGps(): PlatformLocation? = lastKnown(LocationManager.GPS_PROVIDER)

    override fun lastKnownNetwork(): PlatformLocation? = lastKnown(LocationManager.NETWORK_PROVIDER)

    private fun lastKnown(provider: String): PlatformLocation? {
        if (!hasFineLocationPermission()) return null
        return try {
            locationManager.getLastKnownLocation(provider)?.toPlatform()
        } catch (_: Exception) {
            null
        }
    }

    private fun Location.toPlatform(): PlatformLocation {
        val mock = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            isMock
        } else {
            @Suppress("DEPRECATION")
            isFromMockProvider
        }
        val elapsed = if (elapsedRealtimeNanos > 0L) {
            elapsedRealtimeNanos / 1_000_000L
        } else {
            SystemClock.elapsedRealtime()
        }
        return PlatformLocation(
            provider = provider ?: "unknown",
            latitude = latitude,
            longitude = longitude,
            altitudeMeters = if (hasAltitude()) altitude else null,
            accuracyMeters = if (hasAccuracy()) accuracy else null,
            speedMetersPerSecond = if (hasSpeed()) speed else null,
            bearingDegrees = if (hasBearing()) bearing else null,
            timeMs = time,
            elapsedRealtimeMs = elapsed,
            isMock = mock,
        )
    }
}
