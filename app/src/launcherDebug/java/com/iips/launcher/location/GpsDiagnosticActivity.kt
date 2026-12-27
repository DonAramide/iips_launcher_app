package com.iips.launcher.location

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.iips.launcher.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * LAB-only GPS diagnostic screen. Not packaged in release builds.
 */
class GpsDiagnosticActivity : AppCompatActivity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusView: TextView
    private lateinit var nmeaView: TextView
    private val refresh = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.DEBUG) {
            finish()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        statusView = TextView(this).apply { textSize = 13f }
        nmeaView = TextView(this).apply { textSize = 12f }
        root.addView(statusView)
        root.addView(button("Start GPS") {
            DeviceLocationResolver.ensureStarted(this)
            DeviceLocationResolver.engineOrNull()?.start()
        })
        root.addView(button("Stop GPS") { DeviceLocationResolver.engineOrNull()?.stop() })
        root.addView(button("Request single location") {
            scope.launch {
                DeviceLocationResolver.current(this@GpsDiagnosticActivity)
                render()
            }
        })
        root.addView(button("Restart acquisition") { DeviceLocationResolver.restart(this) })
        root.addView(button("View sanitized NMEA diagnostics") { render(showNmea = true) })
        root.addView(nmeaView)
        setContentView(ScrollView(this).apply { addView(root) })
        DeviceLocationResolver.ensureStarted(this)
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { onClick() }
        }

    private fun render(showNmea: Boolean = false) {
        val snap = DeviceLocationResolver.snapshot()
        statusView.text = if (snap == null) {
            "Engine not started"
        } else {
            buildString {
                appendLine("Android: ${android.os.Build.VERSION.RELEASE} / API ${snap.androidApiLevel}")
                appendLine("GPS provider available: ${snap.gpsProviderAvailable}")
                appendLine("GPS enabled: ${snap.gpsEnabled}")
                appendLine("Permission granted: ${snap.permissionGranted}")
                appendLine("NMEA listener registered: ${snap.nmeaListenerRegistered}")
                appendLine("NMEA listener registration: ${snap.nmeaListenerRegistrationResult}")
                appendLine("NMEA sentences: total=${snap.totalNmeaSentences} valid=${snap.validNmeaSentences} invalid=${snap.invalidNmeaSentences}")
                appendLine("GGA/RMC/GSA/GSV: ${snap.ggaMessageCount}/${snap.rmcMessageCount}/${snap.gsaMessageCount}/${snap.gsvMessageCount}")
                appendLine("Satellites in view: ${snap.satellitesInView ?: "unknown"}")
                appendLine("Satellites in use: ${snap.satellitesInUse ?: "unknown"}")
                appendLine("Fix quality: ${snap.fixQuality ?: "unknown"}")
                appendLine("RMC status: ${snap.rmcStatus ?: "unknown"}")
                appendLine("Raw NMEA latitude: ${snap.rawNmeaLatitude ?: "none"}")
                appendLine("Raw NMEA longitude: ${snap.rawNmeaLongitude ?: "none"}")
                appendLine("Raw coordinate changes: ${snap.rawCoordinateChangeCount}")
                appendLine("Validated latitude: ${snap.latitude ?: "none"}")
                appendLine("Validated longitude: ${snap.longitude ?: "none"}")
                appendLine("Coordinate validity: ${snap.coordinateValidity}")
                appendLine("NMEA callbacks: ${snap.nmeaCallbackCount}")
                appendLine("First NMEA callback: ${snap.firstNmeaCallbackTimestamp ?: "none"}")
                appendLine("Last NMEA callback: ${snap.lastNmeaCallbackTimestamp ?: "none"}")
                appendLine("Native location callbacks: ${snap.nativeLocationCallbackCount}")
                appendLine("GNSS status callbacks: ${snap.gnssStatusCallbackCount}")
                appendLine("C/N0: ${if (snap.satelliteCn0DbHz.isEmpty()) "unknown" else snap.satelliteCn0DbHz.joinToString()}")
                appendLine("Horizontal accuracy m: ${snap.horizontalAccuracyMeters ?: "unknown"}")
                appendLine("HDOP: ${snap.hdop ?: "unknown"}")
                appendLine("Acquisition duration ms: ${snap.acquisitionDurationMs ?: "none"}")
                appendLine("TTFF ms: ${snap.timeToFirstFixMs ?: "none"}")
                appendLine("Last valid fix: ${snap.lastValidFixTimestamp ?: "none"}")
                appendLine("Freshness age ms: ${snap.ageMs ?: "none"}")
                appendLine("State: ${snap.status}")
                appendLine("Diagnostic states: ${snap.diagnosticStates.joinToString()}")
                appendLine("Source: ${snap.source}")
                appendLine("Eligible for geofence: ${snap.eligibleForGeofence}")
            }
        }
        if (showNmea) {
            val lines = DeviceLocationResolver.engineOrNull()?.sanitizedNmeaDiagnostics().orEmpty()
            nmeaView.text = if (lines.isEmpty()) "No sanitized NMEA yet" else lines.joinToString("\n")
        }
    }
}
