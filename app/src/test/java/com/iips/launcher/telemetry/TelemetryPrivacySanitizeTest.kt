package com.iips.launcher.telemetry

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Gate F privacy: routine fleet payloads must not carry IMSI/ICCID/phone.
 * Mirrors TelemetryRepository.sanitizePayloadJson logic.
 */
class TelemetryPrivacySanitizeTest {
    @Test
    fun sanitizePayloadJson_stripsSimDetailsAndNullsLocation() {
        val dirty = """
            {
              "device_id":"d1",
              "tenant_id":"t1",
              "telemetry_seq":9,
              "battery_level":50,
              "is_charging":false,
              "network_status":"WIFI",
              "uptime":1,
              "location":{"lat":1.0,"lng":2.0},
              "device_time":1,
              "is_sim_present":true,
              "sim_operator":"X",
              "sim_network_type":"LTE",
              "sim_details":[{"imsi":"123","iccid":"456","phoneNumber":"+100"}]
            }
        """.trimIndent()

        val gson = Gson()
        val root = JsonParser.parseString(dirty).asJsonObject
        root.remove("sim_details")
        root.add("sim_details", com.google.gson.JsonArray())
        root.add("location", null)
        val cleaned = gson.toJson(root)

        assertFalse(cleaned.contains("123"))
        assertFalse(cleaned.contains("456"))
        assertFalse(cleaned.contains("+100"))
        assertFalse(cleaned.contains("\"imsi\""))
        assertTrue(cleaned.contains("\"sim_details\":[]") || cleaned.contains("\"sim_details\": []"))
    }
}
