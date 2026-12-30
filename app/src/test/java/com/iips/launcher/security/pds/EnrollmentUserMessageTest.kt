package com.iips.launcher.security.pds

import org.junit.Assert.assertEquals
import org.junit.Test

class EnrollmentUserMessageTest {
    @Test
    fun mapsExpiredAttestationCertificateToDeviceMessage() {
        val error = PdsEnrollmentHttpException(
            403,
            "attestation_failed: attestation_certificate_expired_or_not_yet_valid",
        )
        assertEquals(EnrollmentUserMessage.EXPIRED_DEVICE_CERTIFICATE, EnrollmentUserMessage.from(error))
    }

    @Test
    fun mapsExpiredEnrollmentTokenToExpiredQrMessage() {
        val error = Exception("enrollment_token_expired")
        assertEquals(EnrollmentUserMessage.EXPIRED_QR, EnrollmentUserMessage.from(error))
    }
}
