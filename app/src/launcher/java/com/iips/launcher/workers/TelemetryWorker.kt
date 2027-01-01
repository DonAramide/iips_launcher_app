package com.iips.launcher.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.iips.launcher.core.HardwareProvider
import com.iips.launcher.location.CallHomeLocationReporter
import com.iips.launcher.network.ConfigService
import com.iips.launcher.network.models.HeartbeatRequest
import com.iips.launcher.storage.SecurePreferences
import com.iips.launcher.telemetry.TelemetryManager
import com.iips.launcher.telemetry.TelemetryRepository
import com.iips.launcher.telemetry.TelemetrySequenceManager
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Gate F — periodic fleet heartbeat + offline queue drain.
 * Location is always null on this plane. Sensitive SIM fields are never sent.
 */
@HiltWorker
class TelemetryWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val repository: TelemetryRepository,
    private val sequenceManager: TelemetrySequenceManager,
    private val telemetryManager: TelemetryManager,
    private val configService: ConfigService,
) : CoroutineWorker(context, workerParams) {

    companion object {
        private const val TAG = "TelemetryWorker"
        private const val WORK_NAME = "com.iips.launcher.work.TELEMETRY_SYNC"

        fun schedule(context: Context) {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                .build()

            // Run ASAP so portal last-seen / battery refresh without waiting a minute.
            val request = androidx.work.OneTimeWorkRequestBuilder<TelemetryWorker>()
                .setConstraints(constraints)
                .setInitialDelay(0, java.util.concurrent.TimeUnit.SECONDS)
                .build()

            androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME,
                androidx.work.ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        Log.d(TAG, "TelemetryWorker executing...")

        try {
            if (!SecurePreferences.isRegistered(context)) {
                Log.w(TAG, "Device not registered, skipping heartbeat")
                return Result.success()
            }
            com.iips.launcher.location.DeviceLocationResolver.ensureStarted(context)

            if (SecurePreferences.getDeviceId(context) == null) return Result.success()
            val token = SecurePreferences.getDeviceToken(context) ?: return Result.success()

            // Always attempt to drain older queued snapshots first (original seq preserved).
            telemetryManager.flushOfflineQueue()

            val heartbeat = collectTelemetry(context)
            Log.d(
                TAG,
                "Sending heartbeat seq=${heartbeat.telemetrySeq} battery=${heartbeat.batteryLevel} net=${heartbeat.networkStatus}",
            )

            val response = repository.sendHeartbeat(token, heartbeat)

            if (response.isSuccessful) {
                Log.d(TAG, "Heartbeat sent successfully")
                SecurePreferences.getEncryptedPrefs(context).edit()
                    .putLong("last_telemetry_sync_time", System.currentTimeMillis())
                    .apply()
                // Drain again in case new offline rows arrived.
                telemetryManager.flushOfflineQueue()
                CallHomeLocationReporter.reportOverHttp(context, configService)
            } else if (response.code() == 401 || response.code() == 403) {
                Log.e(TAG, "Heartbeat auth rejected (${response.code()}); not retrying payload")
                return Result.success()
            } else if (response.code() == 409) {
                // Live seq already accepted/stale — do not enqueue a duplicate of this snapshot.
                Log.w(TAG, "Heartbeat seq conflict 409; skipping enqueue")
                telemetryManager.flushOfflineQueue()
            } else {
                Log.e(TAG, "Heartbeat failed: ${response.code()}")
                repository.saveToOfflineQueue(heartbeat)
                return Result.retry()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in TelemetryWorker", e)
            return Result.retry()
        } finally {
            schedule(context)
        }
        return Result.success()
    }

    private suspend fun collectTelemetry(context: Context): HeartbeatRequest {
        val batteryInfo = HardwareProvider.getBatteryInfo(context)
        val networkInfo = HardwareProvider.getNetworkInfo(context)
        val simInfo = HardwareProvider.getSimInfo(context)

        // Gate F / Gate B: no GPS on fleet heartbeat; no IMSI/ICCID/phone.
        return HeartbeatRequest(
            deviceId = SecurePreferences.getDeviceId(context) ?: "unknown",
            tenantId = SecurePreferences.getTenantId(context) ?: "default",
            telemetrySeq = sequenceManager.getNextSequence(),
            batteryLevel = batteryInfo.level,
            isCharging = batteryInfo.charging,
            networkStatus = if (networkInfo.isConnected) networkInfo.type else "offline",
            uptime = android.os.SystemClock.elapsedRealtime() / 1000,
            location = null,
            deviceTime = System.currentTimeMillis(),
            isSimPresent = simInfo.isPresent,
            simOperator = simInfo.simOperator,
            simNetworkType = simInfo.simNetworkType,
            simDetails = emptyList(),
            storageFreePercent = HardwareProvider.getStorageFreePercent(context),
            ramFreePercent = HardwareProvider.getRamFreePercent(context),
            cpuFreePercent = HardwareProvider.getCpuFreePercent(),
            ipAddress = HardwareProvider.getCurrentIpAddress(context),
        )
    }
}
