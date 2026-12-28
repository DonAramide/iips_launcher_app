package com.iips.launcher.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared location facade for call-home, telemetry and geofencing.
 * Native GPS is primary. Direct NMEA is the secondary source when the
 * Android GPS provider does not return a usable fix. Last-known coordinates
 * are diagnostic only and are never substituted as a fresh operational fix.
 */
object DeviceLocationResolver {
    private const val TAG = "DeviceLocationResolver"

    private val started = AtomicBoolean(false)
    private val listeners = CopyOnWriteArrayList<(Location) -> Unit>()
    // NMEA sentences arrive many times per second; consumers only need periodic fixes.
    private const val FIX_DISPATCH_INTERVAL_MS = 3_000L
    private val lastDispatchMs = AtomicLong(0L)

    @Volatile
    private var engine: NmeaLocationEngine? = null

    @Volatile
    private var appContext: Context? = null

    fun hasPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    fun engineOrNull(): NmeaLocationEngine? = engine

    fun snapshot(): NmeaLocationSnapshot? = engine?.snapshot()

    fun addFixListener(listener: (Location) -> Unit) {
        listeners.add(listener)
    }

    fun removeFixListener(listener: (Location) -> Unit) {
        listeners.remove(listener)
    }

    fun lastKnown(context: Context): Location? {
        ensureStarted(context)
        return engine?.operationalFix()?.toAndroidLocation()
    }

    fun diagnosticLastKnown(context: Context): Location? {
        ensureStarted(context)
        val platform = engine?.diagnosticLastKnown() ?: return null
        return platform.toAndroidLocation()
    }

    suspend fun current(context: Context): Location? = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) {
            Log.w(TAG, "Location permission missing")
            return@withContext null
        }
        ensureStarted(context)
        val currentEngine = engine ?: return@withContext null
        currentEngine.operationalFix()?.toAndroidLocation()?.let { fix ->
            logFix("Using fresh", fix)
            return@withContext fix
        }
        val timeout = currentEngine.snapshot().let { 20_000L }
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < deadline) {
            currentEngine.operationalFix()?.toAndroidLocation()?.let { fix ->
                logFix("Got", fix)
                return@withContext fix
            }
            delay(250)
        }
        currentEngine.markTimeout()
        val state = currentEngine.snapshot().status
        val snap = currentEngine.snapshot()
        Log.w(
            TAG,
            "No fresh GPS or NMEA fix available state=$state nmeaCallbacks=${snap.nmeaCallbackCount} " +
                "nativeCallbacks=${snap.nativeLocationCallbackCount} gnssStatus=${snap.gnssStatusCallbackCount} " +
                "reason=${snap.coordinateValidity}",
        )
        null
    }

    fun ensureStarted(context: Context) {
        if (!hasPermission(context)) return
        appContext = context.applicationContext
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val nmeaFirst = shouldUseNmeaFirst()
        val created = NmeaLocationEngine(
            platform = AndroidGnssPlatform(app),
            config = NmeaAcquisitionConfig(
                nmeaFirst = nmeaFirst,
                allowNetworkFallback = true,
                allowLastKnownForOperations = false,
                logRawNmea = false,
                logPreciseLocation = false,
            ),
        )
        created.addListener { snap ->
            if (listeners.isEmpty() || !snap.isValid || !snap.eligibleForGeofence) return@addListener
            val now = SystemClock.elapsedRealtime()
            val last = lastDispatchMs.get()
            if (last != 0L && now - last < FIX_DISPATCH_INTERVAL_MS) return@addListener
            if (!lastDispatchMs.compareAndSet(last, now)) return@addListener
            val location = snap.toAndroidLocation() ?: return@addListener
            listeners.forEach { listener ->
                try {
                    listener(location)
                } catch (_: Exception) {
                }
            }
        }
        engine = created
        created.start()
        Log.i(TAG, "NMEA engine started nmeaFirst=$nmeaFirst sdk=${Build.VERSION.SDK_INT}")
    }

    fun restart(context: Context) {
        engine?.restart() ?: ensureStarted(context)
    }

    fun stop() {
        engine?.stop()
        started.set(false)
    }

    private fun shouldUseNmeaFirst(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val model = Build.MODEL.orEmpty()
        return Build.VERSION.SDK_INT <= 27 ||
            model.contains("MP45", ignoreCase = true) ||
            manufacturer.contains("alps", ignoreCase = true)
    }

    private fun logFix(prefix: String, location: Location) {
        Log.i(TAG, "$prefix ${location.provider} fix ageMs=${ageMs(location)}")
    }

    private fun ageMs(location: Location): Long {
        val elapsed = location.elapsedRealtimeNanos
        return if (elapsed > 0L) {
            ((SystemClock.elapsedRealtimeNanos() - elapsed) / 1_000_000L).coerceAtLeast(0L)
        } else {
            0L
        }
    }

    private fun NmeaLocationSnapshot.toAndroidLocation(): Location? {
        val lat = latitude ?: return null
        val lng = longitude ?: return null
        return Location(provider ?: "gps").apply {
            latitude = lat
            longitude = lng
            time = timestamp ?: System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            altitudeMeters?.let { altitude = it }
            horizontalAccuracyMeters?.let { accuracy = it }
            speedMetersPerSecond?.let { speed = it }
            bearingDegrees?.let { bearing = it }
        }
    }

    private fun PlatformLocation.toAndroidLocation(): Location {
        val src = this
        return Location(src.provider).apply {
            latitude = src.latitude
            longitude = src.longitude
            time = src.timeMs
            elapsedRealtimeNanos = src.elapsedRealtimeMs * 1_000_000L
            src.altitudeMeters?.let { altitude = it }
            src.accuracyMeters?.let { accuracy = it }
            src.speedMetersPerSecond?.let { speed = it }
            src.bearingDegrees?.let { bearing = it }
        }
    }
}
