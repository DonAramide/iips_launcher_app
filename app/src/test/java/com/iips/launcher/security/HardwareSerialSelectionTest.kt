package com.iips.launcher.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareSerialSelectionTest {
    @Test
    fun prefersAboutSerialOverAndroidIdShapedBuildSerial() {
        val selected = SecurityUtils.firstUsableHardwareSerial(
            listOf("98220514989069", "9bdb0ae7533acfcf", "0123456789ABCDEF"),
        )
        assertEquals("98220514989069", selected)
    }

    @Test
    fun skipsPlaceholderAndUnknownBeforeARealSerial() {
        val selected = SecurityUtils.firstUsableHardwareSerial(
            listOf("unknown", "0123456789ABCDEF", " ", null, "P332600114704"),
        )
        assertEquals("P332600114704", selected)
    }

    @Test
    fun detectsAnfuTerminalsByBrand() {
        assertTrue(AnfuSerialReader.isAnfuDevice("SZANFU", "alps"))
        assertFalse(AnfuSerialReader.isAnfuDevice("HorizonPay", "HorizonPay"))
        assertFalse(AnfuSerialReader.isAnfuDevice(null, null))
    }

    @Test
    fun normalizesAnfuSerial() {
        assertEquals("706990001058", AnfuSerialReader.normalize(" 706990001058\u0000"))
        assertNull(AnfuSerialReader.normalize(""))
        assertNull(AnfuSerialReader.normalize(null))
    }

    @Test
    fun readsNexgoTerminalSerial() {
        assertTrue(SecurityUtils.isNexgoDevice("nexgo", "nexgo"))
        assertFalse(SecurityUtils.isNexgoDevice("SZANFU", "alps"))
        assertEquals("N820W338602", SecurityUtils.nexgoSerial("N820W338602", null))
        assertEquals("N820W338602", SecurityUtils.nexgoSerial("", "XGD|vendor|N820W338602|1"))
        assertNull(SecurityUtils.nexgoSerial(null, "OTHER|vendor|12345678|1"))
    }

    @Test
    fun readsDspreadTerminalSerial() {
        assertTrue(SecurityUtils.isDspreadDevice("Dspread", "Dspread"))
        assertFalse(SecurityUtils.isDspreadDevice("nexgo", "nexgo"))
        assertEquals(
            "01620110202310140116",
            SecurityUtils.firstUsableHardwareSerial(listOf("", "01620110202310140116")),
        )
    }

    @Test
    fun readsNewposTerminalSerial() {
        assertTrue(NewposSerialReader.isNewposDevice("NEWPOS", "NEWPOS"))
        assertFalse(NewposSerialReader.isNewposDevice("nexgo", "nexgo"))
        assertEquals("H3R000700037704", NewposSerialReader.normalize("H3R000700037704\u0000"))
        assertNull(NewposSerialReader.normalize(""))
    }

    @Test
    fun rejectsAndroidIdShapedValues() {
        assertNull(SecurityUtils.firstUsableHardwareSerial(listOf("9bdb0ae7533acfcf", "unknown")))
    }
}
