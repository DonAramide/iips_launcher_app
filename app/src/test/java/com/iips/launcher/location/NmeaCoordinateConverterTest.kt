package com.iips.launcher.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NmeaCoordinateConverterTest {
    @Test
    fun convertsNorthernAndEasternExample() {
        assertEquals(6.6187233333, NmeaCoordinateConverter.latitude("0637.1234", "N")!!, 1e-9)
        assertEquals(3.5094633333, NmeaCoordinateConverter.longitude("00330.5678", "E")!!, 1e-9)
    }

    @Test
    fun convertsSouthernAndWesternAsNegative() {
        assertEquals(-6.6187233333, NmeaCoordinateConverter.latitude("0637.1234", "S")!!, 1e-9)
        assertEquals(-3.5094633333, NmeaCoordinateConverter.longitude("00330.5678", "W")!!, 1e-9)
    }

    @Test
    fun rejectsInvalidMinutesAndHemisphere() {
        assertNull(NmeaCoordinateConverter.latitude("0660.0000", "N"))
        assertNull(NmeaCoordinateConverter.latitude("0637.1234", "E"))
        assertNull(NmeaCoordinateConverter.longitude("00330.5678", "N"))
        assertNull(NmeaCoordinateConverter.toDecimalDegrees("", "N"))
    }

    @Test
    fun rejectsOutOfRangeCoordinates() {
        assertNull(NmeaCoordinateConverter.latitude("9100.0000", "N"))
        assertNull(NmeaCoordinateConverter.longitude("18100.0000", "E"))
    }
}
