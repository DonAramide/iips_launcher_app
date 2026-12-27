package com.iips.launcher.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NmeaSentenceParserTest {
    private val parser = NmeaSentenceParser()

    @Test
    fun extractsValidGgaCoordinates() {
        val sentence = parser.parseSentence(nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,"), 1L, 2L)!!
        assertTrue(sentence.checksumValid)
        val gga = parser.parseGga(sentence)!!
        assertEquals(6.6187233333, gga.latitude!!, 1e-9)
        assertEquals(3.5094633333, gga.longitude!!, 1e-9)
        assertEquals(1, gga.fixQuality)
        assertEquals(8, gga.satellitesInUse)
        assertEquals(0.9, gga.hdop!!, 0.0)
    }

    @Test
    fun extractsValidRmcCoordinates() {
        val sentence = parser.parseSentence(nmea("GNRMC,092750.000,A,0637.1234,N,00330.5678,E,0.0,0.0,271226,,,A"), 1L, 2L)!!
        val rmc = parser.parseRmc(sentence)!!
        assertEquals("A", rmc.status)
        assertEquals(6.6187233333, rmc.latitude!!, 1e-9)
        assertEquals(3.5094633333, rmc.longitude!!, 1e-9)
    }

    @Test
    fun parsesCombinedGnssTalkersAndPreservesEmptyFields() {
        val gsv = parser.parseSentence(nmea("GPGSV,3,1,11,30,74,349,,06,68,258,,07,43,025,,11,42,306,"), 1L, 2L)!!
        assertEquals("GP", gsv.talker)
        assertEquals("GSV", gsv.type)
        assertTrue(gsv.fields.contains(""))
        assertTrue(parser.parseGsv(gsv)!!.snrDbHz.isEmpty())
        val measured = parser.parseSentence(nmea("GPGSV,1,1,04,20,64,065,32,12,62,268,28,15,60,352,19,13,52,264,22"), 1L, 2L)!!
        assertEquals(listOf(32f, 28f, 19f, 22f), parser.parseGsv(measured)!!.snrDbHz)
        val gl = parser.parseSentence(nmea("GLGSA,A,1,,,,,,,,,,,,,99.99,99.99,1.00"), 1L, 2L)!!
        assertEquals("GL", gl.talker)
        assertNotNull(parser.parseGsa(gl))
    }

    @Test
    fun rejectsInvalidChecksumMalformedAndEmpty() {
        val bad = parser.parseSentence("\$GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,*00", 1L, 2L)!!
        assertFalse(bad.checksumValid)
        assertNull(parser.parseSentence("", 1L, 2L))
        assertNull(parser.parseSentence("not-nmea", 1L, 2L))
        val unsupported = parser.parseSentence(nmea("PMTK605"), 1L, 2L)!!
        assertFalse(NmeaSentenceParser.isSupportedType(unsupported.type))
    }

    @Test
    fun reassemblesFragmentedInput() {
        val full = nmea("GNGGA,092750.000,0637.1234,N,00330.5678,E,1,08,0.9,15.4,M,46.9,M,,")
        val first = parser.ingest(full.substring(0, 12), 1L, 2L)
        assertTrue(first.isEmpty())
        val second = parser.ingest(full.substring(12) + "\r\n", 1L, 2L)
        assertEquals(1, second.size)
        assertTrue(second[0].checksumValid)
    }

    @Test
    fun capturedMp45pSentencesHaveValidChecksumsAndNoFix() {
        val gga = parser.parseSentence("\$GNGGA,035723.992,0637.4898,N,00328.7256,E,0,0,,-20.7,M,20.7,M,,*42", 1L, 2L)!!
        val rmc = parser.parseSentence("\$GNRMC,035723.992,V,0637.4898,N,00328.7256,E,0.000,0.00,271226,,,N*58", 1L, 2L)!!
        assertTrue(gga.checksumValid)
        assertTrue(rmc.checksumValid)
        assertEquals(0, parser.parseGga(gga)!!.fixQuality)
        assertEquals("V", parser.parseRmc(rmc)!!.status)
        assertNull(NmeaFixValidator.validateGga(parser.parseGga(gga)!!, 1L, 15_000L))
        assertNull(NmeaFixValidator.validateRmc(parser.parseRmc(rmc)!!, 1L, 15_000L))
    }
}
