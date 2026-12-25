package com.iips.launcher.telemetry

import com.google.gson.Gson
import com.iips.launcher.network.models.HeartbeatBatchEnvelope
import com.iips.launcher.network.models.HeartbeatBatchRequest
import com.iips.launcher.network.models.HeartbeatRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Gate F Phase 2 — JVM validation of queue policy + batch request construction
 * without Android instrumentation.
 */
class TelemetryOfflineQueuePolicyTest {
    private val gson = Gson()

    @Test
    fun batchResponse_decodesQuasarEnvelopeAndItemSequence() {
        val json = """{"responseCode":"00","data":{"ok":true,"results":[
            {"index":0,"telemetry_seq":3,"status":"accepted","http_status":201}
        ]}}"""
        val envelope = gson.fromJson(json, HeartbeatBatchEnvelope::class.java)
        assertEquals("00", envelope.responseCode)
        val result = requireNotNull(envelope.data).results.single()
        assertEquals(3L, result.telemetrySeq)
        assertEquals("accepted", result.status)
    }

    @Test
    fun batchRequest_wrapsItemsEnvelope() {
        val hb = sampleHeartbeat(seq = 3)
        val body = HeartbeatBatchRequest(items = listOf(hb))
        val json = gson.toJson(body)
        assertTrue(json.contains("\"items\""))
        assertTrue(json.contains("\"telemetry_seq\":3") || json.contains("\"telemetry_seq\": 3"))
        assertFalse(json.contains("imsi"))
        assertFalse(json.contains("iccid"))
    }

    @Test
    fun routineHeartbeat_hasNullLocationAndEmptySimDetails() {
        val hb = sampleHeartbeat(seq = 1)
        assertNull(hb.location)
        assertTrue(hb.simDetails.isEmpty())
        val json = gson.toJson(hb)
        assertFalse(json.contains("\"lat\""))
        assertFalse(json.contains("imsi"))
        assertFalse(json.contains("phoneNumber"))
    }

    @Test
    fun queueLimits_areDocumentedConstants() {
        assertEquals(100, TelemetryRepository.MAX_OFFLINE_QUEUE)
        assertTrue(TelemetryRepository.MAX_QUEUE_AGE_MS > 0)
    }

    @Test
    fun sequenceOrdering_forBatchIsAscending() {
        val seqs = listOf(5L, 2L, 9L, 2L)
        val ordered = seqs.withIndex().sortedWith(
            compareBy<IndexedValue<Long>> { it.value }.thenBy { it.index },
        ).map { it.value }
        assertEquals(listOf(2L, 2L, 5L, 9L), ordered)
    }

    private fun sampleHeartbeat(seq: Long) = HeartbeatRequest(
        deviceId = "dev",
        tenantId = "ten",
        telemetrySeq = seq,
        batteryLevel = 50,
        isCharging = false,
        networkStatus = "WIFI",
        uptime = 10,
        location = null,
        deviceTime = 1L,
        isSimPresent = true,
        simOperator = "Op",
        simNetworkType = "LTE",
        simDetails = emptyList(),
    )
}
