package com.iips.launcher.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NmeaFixValidatorTest {
    private val parser = NmeaSentenceParser()

    @Test
    fun rejectsGgaQualityZero() {
        val gga = parser.parseGga(parser.parseSentence(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,0,00,99.9,15.4,M,46.9,M,,"), 10L, 20L)!!)!!
        assertNull(NmeaFixValidator.validateGga(gga, 10L, 15_000L))
    }

    @Test
    fun rejectsRmcInvalidStatus() {
        val rmc = parser.parseRmc(parser.parseSentence(nmea("GNRMC,092750.000,V,0637.1234,N,00330.5678,E,0.0,0.0,271226,,,N"), 10L, 20L)!!)!!
        assertNull(NmeaFixValidator.validateRmc(rmc, 10L, 15_000L))
    }

    @Test
    fun rejectsEstimatedAndSimulatedModes() {
        val estimated = parser.parseRmc(parser.parseSentence(nmea("GNRMC,092750.000,A,0637.1234,N,00330.5678,E,0.0,0.0,271226,,,E"), 10L, 20L)!!)!!
        val simulated = parser.parseRmc(parser.parseSentence(nmea("GNRMC,092750.000,A,0637.1234,N,00330.5678,E,0.0,0.0,271226,,,S"), 10L, 20L)!!)!!
        assertNull(NmeaFixValidator.validateRmc(estimated, 10L, 15_000L))
        assertNull(NmeaFixValidator.validateRmc(simulated, 10L, 15_000L))
    }

    @Test
    fun rejectsStaleCoordinates() {
        val gga = parser.parseGga(parser.parseSentence(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"), 1_000L, 20L)!!)!!
        assertNull(NmeaFixValidator.validateGga(gga, 20_000L, 15_000L))
        assertNotNull(NmeaFixValidator.validateGga(gga, 2_000L, 15_000L))
    }

    @Test
    fun detectsConflictingGgaAndRmcObservations() {
        val gga = NmeaFixValidator.validateGga(
            parser.parseGga(parser.parseSentence(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"), 10L, 20L)!!)!!,
            10L,
            15_000L,
        )!!
        val rmc = NmeaFixValidator.validateRmc(
            parser.parseRmc(parser.parseSentence(nmea("GNRMC,092750.000,A,0640.0000,N,00340.0000,E,0.0,0.0,271226,,,A"), 10L, 20L)!!)!!,
            10L,
            15_000L,
        )!!
        assertTrue(!NmeaFixValidator.consistent(gga, rmc, 50.0))
    }

    @Test
    fun acceptsZeroZeroWhenFixEvidenceIsValid() {
        val gga = parser.parseGga(parser.parseSentence(nmea("GNGGA,092750.000,0000.0000,N,00000.0000,E,1,08,0.9,15.4,M,46.9,M,,"), 10L, 20L)!!)!!
        val fix = NmeaFixValidator.validateGga(gga, 10L, 15_000L)
        assertNotNull(fix)
        assertEquals(0.0, fix!!.latitude, 0.0)
        assertEquals(0.0, fix.longitude, 0.0)
    }
}
