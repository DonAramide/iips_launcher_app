package com.iips.launcher.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrovoDeviceTest {
    @Test
    fun detectsUrovoAndHxyTerminals() {
        assertTrue(UrovoDevice.isUrovoDevice("UROVO", "HXY", "i5300"))
        assertTrue(UrovoDevice.isUrovoDevice("i5300", "HXY", "i5300"))
        assertTrue(UrovoDevice.isUrovoDevice("UROVO", "UROVO", "i5000"))
        assertFalse(UrovoDevice.isUrovoDevice("Telpo", "QUALCOMM", "TPS900"))
        assertFalse(UrovoDevice.isUrovoDevice("NEWPOS", "NEWPOS", "NEW9810"))
    }

    @Test
    fun usesTheFrontCameraWhenThatIsTheOnlyCamera() {
        assertTrue(UrovoDevice.preferFrontCamera(hasBackCamera = false, hasFrontCamera = true))
        assertFalse(UrovoDevice.preferFrontCamera(hasBackCamera = true, hasFrontCamera = true))
        assertFalse(UrovoDevice.preferFrontCamera(hasBackCamera = false, hasFrontCamera = false))
    }
}
