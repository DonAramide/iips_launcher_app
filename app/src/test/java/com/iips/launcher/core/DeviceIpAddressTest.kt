package com.iips.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceIpAddressTest {
    @Test
    fun prefersIpv4OverIpv6() {
        assertEquals(
            "10.23.63.36",
            DeviceIpAddress.preferred(listOf("fe80::1", "10.23.63.36", "2001:db8::10")),
        )
    }

    @Test
    fun skipsLoopbackAndUnspecified() {
        assertNull(DeviceIpAddress.preferred(listOf("127.0.0.1", "0.0.0.0", "::1", "")))
    }

    @Test
    fun stripsIpv6ZoneId() {
        assertEquals("fe80::abcd", DeviceIpAddress.normalize("fe80::abcd%wlan0"))
    }
}
