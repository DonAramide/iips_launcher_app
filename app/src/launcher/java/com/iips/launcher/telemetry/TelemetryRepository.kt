package com.iips.launcher.telemetry

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.iips.launcher.network.ConfigService
import com.iips.launcher.network.models.HeartbeatRequest
import com.iips.launcher.telemetry.data.TelemetryDao
import com.iips.launcher.telemetry.data.TelemetryEntity
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TelemetryRepository @Inject constructor(
    private val telemetryDao: TelemetryDao,
    private val configService: ConfigService
) {
    companion object {
        /** Gate F — bounded offline queue. */
        const val MAX_OFFLINE_QUEUE = 100
        /** Gate F — discard queued rows older than 7 days. */
        const val MAX_QUEUE_AGE_MS = 7L * 24L * 60L * 60L * 1000L
    }

    private val gson = Gson()

    data class QueueStats(
        val pending: Int,
        val oldestAgeMs: Long?,
        val overflowDropped: Int,
        val expiredDropped: Int,
    )

    private var overflowDropped: Int = 0
    private var expiredDropped: Int = 0

    suspend fun saveToOfflineQueue(heartbeat: HeartbeatRequest) {
        expireOldLocked()
        val pending = telemetryDao.countPending()
        if (pending >= MAX_OFFLINE_QUEUE) {
            val overflow = pending - MAX_OFFLINE_QUEUE + 1
            telemetryDao.deleteOldest(overflow)
            overflowDropped += overflow
        }
        // Gate F privacy: never persist sensitive SIM identifiers in the offline queue.
        val sanitized = sanitizeForFleet(heartbeat)
        telemetryDao.insert(
            TelemetryEntity(
                payload = gson.toJson(sanitized),
                timestamp = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun getPendingTelemetry(): List<TelemetryEntity> {
        expireOldLocked()
        return telemetryDao.getPendingBatch()
    }

    suspend fun deleteBatch(ids: List<Long>) {
        if (ids.isEmpty()) return
        telemetryDao.deleteBatch(ids)
    }

    suspend fun queueStats(): QueueStats {
        expireOldLocked()
        val pending = telemetryDao.countPending()
        val oldest = telemetryDao.oldestTimestamp()
        val age = oldest?.let { System.currentTimeMillis() - it }
        return QueueStats(
            pending = pending,
            oldestAgeMs = age,
            overflowDropped = overflowDropped,
            expiredDropped = expiredDropped,
        )
    }

    /**
     * Strip IMSI/ICCID/phone from any JSON payload (including legacy queued rows).
     */
    fun sanitizePayloadJson(payload: String): String {
        return try {
            val root = JsonParser.parseString(payload).asJsonObject
            root.remove("sim_details")
            root.add("sim_details", com.google.gson.JsonArray())
            // Ensure routine location stays null if present.
            if (root.has("location")) {
                root.add("location", null)
            }
            gson.toJson(root)
        } catch (_: Exception) {
            payload
        }
    }

    fun parseHeartbeat(payload: String): HeartbeatRequest {
        val sanitized = sanitizePayloadJson(payload)
        return gson.fromJson(sanitized, HeartbeatRequest::class.java)
    }

    private fun sanitizeForFleet(heartbeat: HeartbeatRequest): HeartbeatRequest {
        return heartbeat.copy(
            location = null,
            simDetails = emptyList(),
        )
    }

    private suspend fun expireOldLocked() {
        val cutoff = System.currentTimeMillis() - MAX_QUEUE_AGE_MS
        val removed = telemetryDao.deleteOlderThan(cutoff)
        if (removed > 0) {
            expiredDropped += removed
        }
    }

    suspend fun sendHeartbeat(
        token: String,
        request: HeartbeatRequest,
    ) = configService.sendHeartbeat("Bearer $token", request)

    suspend fun sendHeartbeatBatch(
        token: String,
        requests: List<HeartbeatRequest>,
    ): retrofit2.Response<com.iips.launcher.network.models.HeartbeatBatchEnvelope> = configService.sendHeartbeatBatch(
        "Bearer $token",
        com.iips.launcher.network.models.HeartbeatBatchRequest(items = requests),
    )
}
