package com.iips.launcher.telemetry

import android.content.Context
import android.util.Log
import com.iips.launcher.core.HardwareProvider
import com.iips.launcher.network.models.HeartbeatRequest
import com.iips.launcher.storage.SecurePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gate F — authoritative offline queue producer/drainer for routine fleet heartbeats.
 * Auth: device JWT only (no ornamental HMAC on Dotroid plane).
 */
@Singleton
class TelemetryManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val telemetryRepository: TelemetryRepository,
    private val sequenceManager: TelemetrySequenceManager,
) {
    companion object {
        private const val TAG = "TelemetryManager"
    }

    suspend fun generateAndQueueHeartbeat() = withContext(Dispatchers.IO) {
        if (!SecurePreferences.isRegistered(context)) {
            Log.w(TAG, "Device not registered, skipping telemetry heartbeat generation")
            return@withContext
        }
        val deviceId = SecurePreferences.getDeviceId(context) ?: return@withContext
        val tenantId = SecurePreferences.getTenantId(context) ?: "default"
        val batteryInfo = HardwareProvider.getBatteryInfo(context)
        val networkInfo = HardwareProvider.getNetworkInfo(context)
        val simInfo = HardwareProvider.getSimInfo(context)

        val heartbeat = HeartbeatRequest(
            deviceId = deviceId,
            tenantId = tenantId,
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
        telemetryRepository.saveToOfflineQueue(heartbeat)
    }

    /**
     * Drain pending Room rows via POST /device/heartbeat/batch.
     * Deletes only after confirmed acceptance or documented terminal 409 duplicate_or_stale.
     */
    suspend fun flushOfflineQueue(): Boolean = withContext(Dispatchers.IO) {
        if (!SecurePreferences.isRegistered(context)) {
            Log.w(TAG, "Device not registered, skipping telemetry batch flush")
            return@withContext false
        }
        val token = SecurePreferences.getDeviceToken(context) ?: return@withContext false
        val pending = telemetryRepository.getPendingTelemetry()
        if (pending.isEmpty()) return@withContext true

        val heartbeats = pending.map { telemetryRepository.parseHeartbeat(it.payload) }
        return@withContext try {
            val response = telemetryRepository.sendHeartbeatBatch(token, heartbeats)
            if (!response.isSuccessful) {
                Log.e(TAG, "Batch flush failed http=${response.code()}")
                return@withContext false
            }
            val envelope = response.body()
            val outcomes = envelope?.data?.results.orEmpty()
            if (envelope?.responseCode != "00" || outcomes.isEmpty()) {
                Log.e(TAG, "Batch flush returned no item outcomes; keeping queued telemetry")
                return@withContext false
            }
            val deleteIds = mutableListOf<Long>()
            outcomes.forEach { result ->
                val entity = pending.getOrNull(result.index) ?: return@forEach
                if (result.telemetrySeq != heartbeats[result.index].telemetrySeq) return@forEach
                when (result.status) {
                    "accepted", "duplicate_or_stale" -> deleteIds.add(entity.id)
                    else -> {
                        if (result.httpStatus == 400 || result.httpStatus == 422) {
                            Log.w(
                                TAG,
                                "Dropping invalid queued telemetry id=${entity.id} code=${result.errorCode}",
                            )
                            deleteIds.add(entity.id)
                        }
                    }
                }
            }
            telemetryRepository.deleteBatch(deleteIds.distinct())
            val stats = telemetryRepository.queueStats()
            Log.i(
                TAG,
                "Batch flush deleted=${deleteIds.size} remaining=${stats.pending} overflowDropped=${stats.overflowDropped} expiredDropped=${stats.expiredDropped}",
            )
            stats.pending == 0
        } catch (e: Exception) {
            Log.e(TAG, "Batch flush failed", e)
            false
        }
    }

    suspend fun queueStats() = telemetryRepository.queueStats()
}
