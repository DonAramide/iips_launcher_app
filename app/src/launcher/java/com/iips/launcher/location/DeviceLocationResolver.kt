package com.iips.launcher.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.OnNmeaMessageListener
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OEM POS terminals such as the Topwise MP45P often have no Google Play Services.
 * Fused Location then fails with SERVICE_INVALID. On this Android 8.1 MediaTek build,
 * LocationManager can also stay silent while GPS NMEA still reports a fix, so call-home
 * keeps a live cache from provider updates and NMEA.
 */
object DeviceLocationResolver {
    private const val TAG = "DeviceLocationResolver"
    private const val FRESH_MAX_AGE_MS = 120_000L
    private const val WAIT_FOR_FIX_MS = 20_000L

    private val started = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var cached: Location? = null

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            remember(location)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
        }

        override fun onProviderEnabled(provider: String) {
            Log.i(TAG, "Provider enabled: $provider")
        }

        override fun onProviderDisabled(provider: String) {
            Log.w(TAG, "Provider disabled: $provider")
        }
    }

    private val nmeaListener = OnNmeaMessageListener { message, timestamp ->
        parseNmea(message, timestamp)?.let { remember(it) }
    }

    @Suppress("DEPRECATION")
    private val legacyNmeaListener = android.location.GpsStatus.NmeaListener { timestamp, nmea ->
        parseNmea(nmea, timestamp)?.let { remember(it) }
    }

    fun hasPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    fun lastKnown(context: Context): Location? {
        cached?.let { return Location(it) }
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = linkedSetOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )
        try {
            providers.addAll(lm.getProviders(true))
        } catch (_: Exception) {
        }
        var best: Location? = null
        for (provider in providers) {
            val loc = try {
                lm.getLastKnownLocation(provider)
            } catch (_: SecurityException) {
                null
            } catch (_: Exception) {
                null
            } ?: continue
            if (!isUsable(loc)) continue
            if (best == null || loc.time > best.time) best = loc
        }
        if (best != null) remember(best)
        return best
    }

    suspend fun current(context: Context): Location? = withContext(Dispatchers.IO) {
        if (!hasPermission(context)) {
            Log.w(TAG, "Location permission missing")
            return@withContext null
        }
        ensureStarted(context)
        val cachedNow = lastKnown(context)
        if (cachedNow != null && ageMs(cachedNow) <= FRESH_MAX_AGE_MS) {
            Log.i(TAG, "Using cached ${cachedNow.provider} ${cachedNow.latitude},${cachedNow.longitude}")
            return@withContext cachedNow
        }
        val deadline = System.currentTimeMillis() + WAIT_FOR_FIX_MS
        while (System.currentTimeMillis() < deadline) {
            val latest = lastKnown(context)
            if (latest != null && isUsable(latest)) {
                Log.i(TAG, "Got ${latest.provider} ${latest.latitude},${latest.longitude}")
                return@withContext latest
            }
            delay(500)
        }
        val stale = lastKnown(context)
        if (stale != null) {
            Log.w(TAG, "Using stale ${stale.provider} ageMs=${ageMs(stale)}")
            return@withContext stale
        }
        Log.w(TAG, "No LocationManager or NMEA fix available")
        null
    }

    fun ensureStarted(context: Context) {
        if (!hasPermission(context)) return
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        mainHandler.post {
            val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm == null) {
                started.set(false)
                return@post
            }
            Log.i(
                TAG,
                "Starting listeners gps=${safeEnabled(lm, LocationManager.GPS_PROVIDER)} " +
                    "network=${safeEnabled(lm, LocationManager.NETWORK_PROVIDER)} sdk=${Build.VERSION.SDK_INT}",
            )
            for (provider in listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            )) {
                try {
                    lm.requestLocationUpdates(provider, 1000L, 0f, locationListener, Looper.getMainLooper())
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to listen on $provider: ${e.message}")
                }
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    lm.addNmeaListener(nmeaListener, mainHandler)
                }
                @Suppress("DEPRECATION")
                lm.addNmeaListener(legacyNmeaListener)
                Log.i(TAG, "NMEA listeners registered")
            } catch (e: Exception) {
                Log.w(TAG, "Unable to listen for NMEA: ${e.message}")
            }
            lastKnown(app)
        }
    }

    private fun remember(location: Location) {
        if (!isUsable(location)) return
        cached = Location(location)
        Log.i(TAG, "Cached ${location.provider} ${location.latitude},${location.longitude} acc=${location.accuracy}")
    }

    private fun isUsable(location: Location): Boolean {
        if (location.latitude == 0.0 && location.longitude == 0.0) return false
        if (location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0) return false
        return true
    }

    private val nmeaLogCount = java.util.concurrent.atomic.AtomicInteger(0)

    private fun parseNmea(raw: String?, timestamp: Long): Location? {
        val blob = raw?.trim().orEmpty()
        if (blob.isEmpty()) return null
        if (nmeaLogCount.getAndIncrement() < 4) {
            Log.i(TAG, "NMEA sample len=${blob.length} ${blob.take(180)}")
        }
        val sentences = blob.split('\n', '\r')
            .flatMap { line -> line.split('$') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { if (it.startsWith("$")) it else "$$it" }
        var parsed: Location? = null
        for (sentence in sentences) {
            val parts = sentence.split(',')
            if (parts.isEmpty()) continue
            val type = parts[0]
            val loc = when {
                type.endsWith("GGA") -> parseGga(parts, timestamp)
                type.endsWith("RMC") -> parseRmc(parts, timestamp)
                else -> null
            }
            if (loc != null) parsed = loc
        }
        return parsed
    }

    private fun parseGga(parts: List<String>, timestamp: Long): Location? {
        if (parts.size < 6) return null
        val quality = parts.getOrNull(6)?.toIntOrNull() ?: 0
        if (quality <= 0) return null
        val lat = nmeaToDecimal(parts[2], parts[3]) ?: return null
        val lng = nmeaToDecimal(parts[4], parts[5]) ?: return null
        return Location("nmea").apply {
            latitude = lat
            longitude = lng
            time = if (timestamp > 0) timestamp else System.currentTimeMillis()
            accuracy = 25f
        }
    }

    private fun parseRmc(parts: List<String>, timestamp: Long): Location? {
        if (parts.size < 7) return null
        if (!parts[2].equals("A", ignoreCase = true)) return null
        val lat = nmeaToDecimal(parts[3], parts[4]) ?: return null
        val lng = nmeaToDecimal(parts[5], parts[6]) ?: return null
        return Location("nmea").apply {
            latitude = lat
            longitude = lng
            time = if (timestamp > 0) timestamp else System.currentTimeMillis()
            accuracy = 25f
        }
    }

    private fun nmeaToDecimal(value: String, hemi: String): Double? {
        if (value.isBlank() || hemi.isBlank()) return null
        val raw = value.toDoubleOrNull() ?: return null
        val degrees = (raw / 100).toInt()
        val minutes = raw - (degrees * 100)
        var decimal = degrees + (minutes / 60.0)
        if (hemi.equals("S", true) || hemi.equals("W", true)) decimal = -decimal
        return decimal
    }

    private fun safeEnabled(lm: LocationManager, provider: String): Boolean =
        try {
            lm.isProviderEnabled(provider)
        } catch (_: Exception) {
            false
        }

    private fun ageMs(location: Location): Long =
        if (location.time > 0) (System.currentTimeMillis() - location.time).coerceAtLeast(0L) else 0L
}
