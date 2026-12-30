package com.iips.launcher.security.pds

/**
 * Turns enrollment failures into short operator messages.
 * Raw HTTP codes and attestation diagnostics stay out of the onboarding screen.
 */
object EnrollmentUserMessage {
    const val EXPIRED_DEVICE_CERTIFICATE =
        "This device security certificate has expired. Enrollment cannot continue until the device certificate is updated."
    const val EXPIRED_QR =
        "Expired QR code. Ask for a new enrollment QR code and scan it again."
    const val INVALID_QR =
        "This enrollment QR code is not valid. Scan a current QR code and try again."
    const val GENERIC =
        "Registration failed. Please try again."

    fun from(error: Throwable): String {
        val raw = messages(error)
        return when {
            raw.contains("attestation_certificate_expired_or_not_yet_valid") ||
                raw.contains("attestation_certificate_not_valid") -> EXPIRED_DEVICE_CERTIFICATE
            raw.contains("enrollment_token_expired") -> EXPIRED_QR
            raw.contains("enrollment_token_revoked") ||
                raw.contains("invalid_enrollment_token") ||
                raw.contains("Invalid Enrollment Token") -> INVALID_QR
            else -> error.message?.trim()?.takeIf { it.isNotEmpty() } ?: GENERIC
        }
    }

    private fun messages(error: Throwable): String {
        val parts = mutableListOf<String>()
        var current: Throwable? = error
        val seen = mutableSetOf<Throwable>()
        while (current != null && seen.add(current)) {
            current.message?.let { parts += it }
            if (current is PdsEnrollmentHttpException) {
                current.errorCode?.let { parts += it }
            }
            current = current.cause
        }
        return parts.joinToString(" ")
    }
}
