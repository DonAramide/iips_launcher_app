package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * PDS-side enrollment binding and terminal-assignment consumer.
 *
 * Quasar remains the authority for the registered serial and the live TID/MID assignment.
 * PDS authenticates the Quasar response against its own enrolled identity, then signs the
 * canonical binding with the device key so the EE can verify it. PDS never invents a serial
 * from an Android property, an operator entry, or an unsigned file.
 */
class PdsEnrollmentBindingCore(
    private val enrollmentState: () -> PdsEnrollmentStateStore.EnrollmentState?,
    private val signer: PdsDeviceKeySigner,
    private val fetcher: QuasarBindingFetcher,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    fun interface QuasarBindingFetcher {
        fun fetch(path: String, body: ByteArray, deviceId: String, signatureHeader: String): FetchResult
    }

    data class FetchResult(val httpStatus: Int, val body: String?)

    sealed class Result {
        data class Bound(val fields: Map<String, String>, val signatureB64Url: String, val publicKeySpkiB64: String) : Result()
        data class Refused(val status: String) : Result()
    }

    fun enrollmentBinding(requestNonce: String): Result =
        consume(
            path = PATH_ENROLLMENT_BINDING,
            requestNonce = requestNonce,
            required = ENROLLMENT_FIELDS,
            canonical = ::canonicalEnrollment,
        )

    fun terminalAssignment(requestNonce: String): Result =
        consume(
            path = PATH_TERMINAL_ASSIGNMENT,
            requestNonce = requestNonce,
            required = ASSIGNMENT_FIELDS,
            canonical = ::canonicalAssignment,
        )

    fun terminalPaymentConfiguration(requestNonce: String): Result =
        consume(
            path = PATH_TERMINAL_PAYMENT_CONFIGURATION,
            requestNonce = requestNonce,
            required = PAYMENT_CONFIGURATION_FIELDS,
            canonical = ::canonicalPaymentConfiguration,
        )

    fun restrictedTerminalConfiguration(requestNonce: String): Result =
        consume(
            path = PATH_RESTRICTED_TERMINAL_CONFIGURATION,
            requestNonce = requestNonce,
            required = RESTRICTED_CONFIGURATION_FIELDS,
            canonical = ::canonicalRestrictedTerminalConfiguration,
            allowRegistered = true,
        )

    private fun consume(
        path: String,
        requestNonce: String,
        required: List<String>,
        canonical: (Map<String, String>) -> String,
        allowRegistered: Boolean = false,
    ): Result {
        if (!NONCE.matches(requestNonce)) return Result.Refused(PdsSigningContract.STATUS_REQUEST_REJECTED)
        val state = try {
            enrollmentState()
        } catch (_: Exception) {
            return Result.Refused(PdsSigningContract.STATUS_INTERNAL_ERROR)
        } ?: return Result.Refused(PdsSigningContract.STATUS_NOT_ENROLLED)
        if (!state.pdsEnrollmentComplete || state.deviceId.isBlank() || state.deviceKeyId.isBlank()) {
            return Result.Refused(PdsSigningContract.STATUS_NOT_ENROLLED)
        }
        if (allowRegistered) {
            if (state.lifecycleState !in setOf("REGISTERED", ACTIVE, "LOCKED")) {
                return Result.Refused(PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE)
            }
        } else if (state.lifecycleState != ACTIVE) {
            return Result.Refused(PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE)
        }
        val fingerprint = runCatching { signer.publicKeyFingerprintSha256() }.getOrNull()
            ?: return Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        if (!fingerprint.equals(state.publicKeyFingerprintSha256.trim(), ignoreCase = true)) {
            return Result.Refused(PdsSigningContract.STATUS_KEY_STATE_INCONSISTENT)
        }

        val body = """{"device_id":"${state.deviceId}","tenant_id":"${state.tenantId}","nonce":"$requestNonce"}"""
            .toByteArray(StandardCharsets.UTF_8)
        val timestampSec = Math.floorDiv(clockEpochMs(), 1000L)
        val transcript = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = "POST",
                path = path,
                canonicalQuery = "",
                bodyBytes = body,
                deviceId = state.deviceId,
                keyId = state.deviceKeyId,
                timestampSec = timestampSec,
                nonce = requestNonce,
            ),
        )
        val requestSig = runCatching { signer.signPayload(transcript) }.getOrNull()
            ?: return Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        val header = "kid=${state.deviceKeyId},ts=$timestampSec,nonce=$requestNonce,sig=$requestSig"
        val fetched = runCatching { fetcher.fetch(path, body, state.deviceId, header) }.getOrNull()
            ?: return Result.Refused(STATUS_BINDING_UNAVAILABLE)
        if (fetched.httpStatus !in 200..299 || fetched.body.isNullOrBlank()) {
            return Result.Refused(STATUS_BINDING_UNAVAILABLE)
        }
        val fields = parseFlatJson(unwrapEnvelope(fetched.body)) ?: return Result.Refused(STATUS_BINDING_REJECTED)
        for (key in required) {
            val value = fields[key]
            val optionalBlank = (path == PATH_RESTRICTED_TERMINAL_CONFIGURATION &&
                (key == "institution_display_name" || key == "display_currency")) ||
                (path == PATH_TERMINAL_PAYMENT_CONFIGURATION && key.startsWith("secondary_"))
            if (value == null || (!optionalBlank && value.isBlank())) {
                return Result.Refused(STATUS_BINDING_REJECTED)
            }
        }
        if (fields["device_id"] != state.deviceId) return Result.Refused(STATUS_BINDING_REJECTED)
        if (fields["tenant_id"] != state.tenantId) return Result.Refused(STATUS_TENANT_MISMATCH)
        if (fields["request_nonce"] != requestNonce) return Result.Refused(STATUS_BINDING_REJECTED)
        if (path == PATH_ENROLLMENT_BINDING) {
            if (fields["lifecycle_state"] != ACTIVE) return Result.Refused(PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE)
            if (fields["key_id"] != state.deviceKeyId) return Result.Refused(STATUS_KEY_MISMATCH)
            if (fields["key_version"] != state.keyVersion.toString()) return Result.Refused(STATUS_KEY_MISMATCH)
            if (!SERIAL.matches(fields["hardware_serial"].orEmpty())) return Result.Refused(STATUS_BINDING_REJECTED)
        } else if (path == PATH_TERMINAL_ASSIGNMENT) {
            if (fields["assignment_status"] != "active") return Result.Refused(STATUS_ASSIGNMENT_UNAVAILABLE)
        } else if (path == PATH_TERMINAL_PAYMENT_CONFIGURATION) {
            if (fields["financial_execution"] != "false" && fields["financial_execution"] != "true") {
                return Result.Refused(STATUS_BINDING_REJECTED)
            }
            if (fields["environment"] != "TEST" && fields["environment"] != "PRODUCTION") {
                return Result.Refused(STATUS_BINDING_REJECTED)
            }
        } else if (path == PATH_RESTRICTED_TERMINAL_CONFIGURATION) {
            if (fields["capability"] != "read_only_restricted_terminal_configuration") {
                return Result.Refused(STATUS_BINDING_REJECTED)
            }
            if (fields["financial_execution"] != "false") return Result.Refused(STATUS_BINDING_REJECTED)
            for (forbidden in RESTRICTED_FORBIDDEN_FIELDS) {
                if (!fields[forbidden].isNullOrBlank()) return Result.Refused(STATUS_BINDING_REJECTED)
            }
        } else {
            return Result.Refused(STATUS_BINDING_REJECTED)
        }
        val expires = fields["expires_at_epoch_ms"]?.toLongOrNull() ?: return Result.Refused(STATUS_BINDING_REJECTED)
        if (clockEpochMs() >= expires) return Result.Refused(STATUS_BINDING_EXPIRED)
        val expectedHash = sha256Hex(canonical(fields))
        if (!expectedHash.equals(fields["quasar_binding_sha256"], ignoreCase = true)) {
            return Result.Refused(STATUS_BINDING_REJECTED)
        }

        val spki = runCatching { signer.publicKeySpkiB64() }.getOrNull()
            ?: return Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        val signed = runCatching { signer.signPayload(canonical(fields).toByteArray(StandardCharsets.UTF_8)) }.getOrNull()
            ?: return Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        return Result.Bound(fields, signed, spki)
    }

    companion object {
        const val PATH_ENROLLMENT_BINDING = "/api/v1/device/pds/enrollment-binding"
        const val PATH_TERMINAL_ASSIGNMENT = "/api/v1/device/pds/terminal-assignment"
        const val PATH_TERMINAL_PAYMENT_CONFIGURATION = "/api/v1/device/pds/terminal-payment-configuration"
        const val PATH_RESTRICTED_TERMINAL_CONFIGURATION = "/api/v1/device/pds/restricted-terminal-configuration"
        const val STATUS_BINDING_UNAVAILABLE = "BINDING_UNAVAILABLE"
        const val STATUS_BINDING_REJECTED = "BINDING_REJECTED"
        const val STATUS_BINDING_EXPIRED = "BINDING_EXPIRED"
        const val STATUS_TENANT_MISMATCH = "TENANT_MISMATCH"
        const val STATUS_KEY_MISMATCH = "KEY_MISMATCH"
        const val STATUS_ASSIGNMENT_UNAVAILABLE = "ASSIGNMENT_UNAVAILABLE"
        private const val ACTIVE = "ACTIVE"
        private val NONCE = Regex("^[A-Za-z0-9_-]{22,128}$")
        private val SERIAL = Regex("^[A-Za-z0-9._-]{4,64}$")
        private val ENROLLMENT_FIELDS = listOf(
            "binding_version", "device_id", "tenant_id", "hardware_serial", "enrollment_identity",
            "lifecycle_state", "key_id", "key_version", "issued_at_epoch_ms", "expires_at_epoch_ms",
            "request_nonce", "quasar_binding_sha256",
        )
        private val ASSIGNMENT_FIELDS = listOf(
            "binding_version", "device_id", "tenant_id", "assignment_id", "terminal_id", "merchant_id",
            "assignment_status", "ptsp_code", "processor_route_authorized", "issued_at_epoch_ms",
            "expires_at_epoch_ms", "request_nonce", "quasar_binding_sha256",
        )
        private val PAYMENT_CONFIGURATION_FIELDS = listOf(
            "binding_version", "device_id", "tenant_id", "assignment_id", "terminal_id", "merchant_id",
            "default_currency", "allowed_currencies", "allowed_transaction_types",
            "processor_routing_profile", "primary_processor", "secondary_processor",
            "secondary_assignment_id", "secondary_terminal_id", "secondary_merchant_id",
            "transaction_limit_minor",
            "payment_enablement_status", "configuration_version", "environment",
            "device_trust_eligibility", "financial_execution", "issued_at_epoch_ms",
            "expires_at_epoch_ms", "request_nonce", "quasar_binding_sha256",
        )
        private val RESTRICTED_CONFIGURATION_FIELDS = listOf(
            "binding_version", "capability", "financial_execution", "device_id", "tenant_id",
            "institution_display_name", "enrollment_identity", "lifecycle_state",
            "attestation_trust_tier", "configuration_sync_status", "display_currency",
            "supported_non_financial_capabilities", "financial_readiness_reason",
            "configuration_version", "issued_at_epoch_ms", "expires_at_epoch_ms",
            "request_nonce", "quasar_binding_sha256",
        )
        private val RESTRICTED_FORBIDDEN_FIELDS = listOf(
            "terminal_id", "merchant_id", "assignment_id", "primary_processor",
            "processor_routing_profile", "processor_credentials", "hardware_serial",
        )

        fun sha256Hex(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun canonicalEnrollment(f: Map<String, String>): String = listOf(
            "pds-enroll-bind-v1",
            "binding_version=${f["binding_version"]}",
            "device_id=${f["device_id"]}",
            "tenant_id=${f["tenant_id"]}",
            "hardware_serial=${f["hardware_serial"]}",
            "enrollment_identity=${f["enrollment_identity"]}",
            "lifecycle_state=${f["lifecycle_state"]}",
            "key_id=${f["key_id"]}",
            "key_version=${f["key_version"]}",
            "issued_at_epoch_ms=${f["issued_at_epoch_ms"]}",
            "expires_at_epoch_ms=${f["expires_at_epoch_ms"]}",
            "request_nonce=${f["request_nonce"]}",
        ).joinToString("\n")

        fun canonicalAssignment(f: Map<String, String>): String = listOf(
            "pds-term-assign-v1",
            "binding_version=${f["binding_version"]}",
            "device_id=${f["device_id"]}",
            "tenant_id=${f["tenant_id"]}",
            "assignment_id=${f["assignment_id"]}",
            "terminal_id=${f["terminal_id"]}",
            "merchant_id=${f["merchant_id"]}",
            "assignment_status=${f["assignment_status"]}",
            "ptsp_code=${f["ptsp_code"]}",
            "processor_route_authorized=${f["processor_route_authorized"]}",
            "issued_at_epoch_ms=${f["issued_at_epoch_ms"]}",
            "expires_at_epoch_ms=${f["expires_at_epoch_ms"]}",
            "request_nonce=${f["request_nonce"]}",
        ).joinToString("\n")

        fun canonicalPaymentConfiguration(f: Map<String, String>): String = listOf(
            "pds-term-paycfg-v2",
            "binding_version=${f["binding_version"]}",
            "device_id=${f["device_id"]}",
            "tenant_id=${f["tenant_id"]}",
            "assignment_id=${f["assignment_id"]}",
            "terminal_id=${f["terminal_id"]}",
            "merchant_id=${f["merchant_id"]}",
            "default_currency=${f["default_currency"]}",
            "allowed_currencies=${f["allowed_currencies"]}",
            "allowed_transaction_types=${f["allowed_transaction_types"]}",
            "processor_routing_profile=${f["processor_routing_profile"]}",
            "primary_processor=${f["primary_processor"]}",
            "secondary_processor=${f["secondary_processor"]}",
            "secondary_assignment_id=${f["secondary_assignment_id"]}",
            "secondary_terminal_id=${f["secondary_terminal_id"]}",
            "secondary_merchant_id=${f["secondary_merchant_id"]}",
            "transaction_limit_minor=${f["transaction_limit_minor"]}",
            "payment_enablement_status=${f["payment_enablement_status"]}",
            "configuration_version=${f["configuration_version"]}",
            "environment=${f["environment"]}",
            "device_trust_eligibility=${f["device_trust_eligibility"]}",
            "financial_execution=${f["financial_execution"]}",
            "issued_at_epoch_ms=${f["issued_at_epoch_ms"]}",
            "expires_at_epoch_ms=${f["expires_at_epoch_ms"]}",
            "request_nonce=${f["request_nonce"]}",
        ).joinToString("\n")

        fun canonicalRestrictedTerminalConfiguration(f: Map<String, String>): String = listOf(
            "pds-restricted-termcfg-v1",
            "binding_version=${f["binding_version"]}",
            "capability=${f["capability"]}",
            "financial_execution=${f["financial_execution"]}",
            "device_id=${f["device_id"]}",
            "tenant_id=${f["tenant_id"]}",
            "institution_display_name=${f["institution_display_name"]}",
            "enrollment_identity=${f["enrollment_identity"]}",
            "lifecycle_state=${f["lifecycle_state"]}",
            "attestation_trust_tier=${f["attestation_trust_tier"]}",
            "configuration_sync_status=${f["configuration_sync_status"]}",
            "display_currency=${f["display_currency"]}",
            "supported_non_financial_capabilities=${f["supported_non_financial_capabilities"]}",
            "financial_readiness_reason=${f["financial_readiness_reason"]}",
            "configuration_version=${f["configuration_version"]}",
            "issued_at_epoch_ms=${f["issued_at_epoch_ms"]}",
            "expires_at_epoch_ms=${f["expires_at_epoch_ms"]}",
            "request_nonce=${f["request_nonce"]}",
        ).joinToString("\n")

        /** Quasar wraps PDS JSON as `{responseCode,responseMessage,data}`. */
        fun unwrapEnvelope(raw: String): String {
            val text = raw.trim()
            val marker = "\"data\":"
            val at = text.indexOf(marker)
            if (!text.contains("\"responseCode\"") || at < 0) return text
            val start = text.indexOf('{', at + marker.length)
            if (start < 0) return text
            var depth = 0
            for (i in start until text.length) {
                when (text[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, i + 1)
                    }
                }
            }
            return text
        }

        /** Minimal object parser for the flat Quasar binding payload. Nested values are refused. */
        fun parseFlatJson(raw: String): Map<String, String>? {
            val text = raw.trim()
            if (!text.startsWith("{") || !text.endsWith("}")) return null
            val out = LinkedHashMap<String, String>()
            val body = text.substring(1, text.length - 1).trim()
            if (body.isEmpty()) return out
            var i = 0
            fun skip() { while (i < body.length && body[i].isWhitespace()) i++ }
            while (i < body.length) {
                skip()
                if (i >= body.length || body[i] != '"') return null
                val keyEnd = body.indexOf('"', i + 1)
                if (keyEnd < 0) return null
                val key = body.substring(i + 1, keyEnd)
                i = keyEnd + 1
                skip()
                if (i >= body.length || body[i] != ':') return null
                i++
                skip()
                if (i >= body.length) return null
                val value = when (body[i]) {
                    '"' -> {
                        val end = body.indexOf('"', i + 1)
                        if (end < 0) return null
                        val v = body.substring(i + 1, end)
                        i = end + 1
                        v
                    }
                    else -> {
                        val start = i
                        while (i < body.length && body[i] != ',' && !body[i].isWhitespace()) i++
                        body.substring(start, i)
                    }
                }
                if (value.startsWith("{") || value.startsWith("[")) return null
                out[key] = value
                skip()
                if (i < body.length) {
                    if (body[i] != ',') return null
                    i++
                }
            }
            return out
        }
    }
}
