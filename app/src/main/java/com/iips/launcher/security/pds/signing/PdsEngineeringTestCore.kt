package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import java.nio.charset.StandardCharsets

/**
 * Isolated engineering TEST transaction client.
 * REGISTERED devices may submit amount/currency/request_id only.
 * PAN, track, PIN and processor credentials are never accepted.
 */
class PdsEngineeringTestCore(
    private val enrollmentState: () -> PdsEnrollmentStateStore.EnrollmentState?,
    private val signer: PdsDeviceKeySigner,
    private val fetcher: PdsEnrollmentBindingCore.QuasarBindingFetcher,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    fun submit(requestNonce: String, requestId: String, amountMinor: Long, currency: String): PdsEnrollmentBindingCore.Result =
        consume(PATH_SUBMIT, requestNonce, requestId, amountMinor, currency)

    fun status(requestNonce: String, requestId: String): PdsEnrollmentBindingCore.Result =
        consume(PATH_STATUS, requestNonce, requestId, 0L, "NGN", statusOnly = true)

    private fun consume(
        path: String,
        requestNonce: String,
        requestId: String,
        amountMinor: Long,
        currency: String,
        statusOnly: Boolean = false,
    ): PdsEnrollmentBindingCore.Result {
        if (!NONCE.matches(requestNonce) || !REQUEST_ID.matches(requestId)) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_REQUEST_REJECTED)
        }
        if (!statusOnly && (amountMinor < 1L || amountMinor > 100_000L || currency != "NGN")) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_REQUEST_REJECTED)
        }
        val state = try {
            enrollmentState()
        } catch (_: Exception) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_INTERNAL_ERROR)
        } ?: return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_NOT_ENROLLED)
        if (!state.pdsEnrollmentComplete || state.deviceId.isBlank() || state.deviceKeyId.isBlank()) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_NOT_ENROLLED)
        }
        if (state.lifecycleState !in setOf("REGISTERED", "ACTIVE", "LOCKED")) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE)
        }
        val fingerprint = runCatching { signer.publicKeyFingerprintSha256() }.getOrNull()
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        if (!fingerprint.equals(state.publicKeyFingerprintSha256.trim(), ignoreCase = true)) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_KEY_STATE_INCONSISTENT)
        }

        val bodyJson = if (statusOnly) {
            """{"device_id":"${state.deviceId}","tenant_id":"${state.tenantId}","nonce":"$requestNonce","request_id":"$requestId"}"""
        } else {
            """{"device_id":"${state.deviceId}","tenant_id":"${state.tenantId}","nonce":"$requestNonce","request_id":"$requestId","amount_minor":$amountMinor,"currency":"$currency"}"""
        }
        val body = bodyJson.toByteArray(StandardCharsets.UTF_8)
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
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        val header = "kid=${state.deviceKeyId},ts=$timestampSec,nonce=$requestNonce,sig=$requestSig"
        val fetched = runCatching { fetcher.fetch(path, body, state.deviceId, header) }.getOrNull()
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_UNAVAILABLE)
        if (fetched.httpStatus !in 200..299 || fetched.body.isNullOrBlank()) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_UNAVAILABLE)
        }
        val fields = PdsEnrollmentBindingCore.parseFlatJson(PdsEnrollmentBindingCore.unwrapEnvelope(fetched.body))
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        for (key in REQUIRED) {
            if (fields[key].isNullOrBlank()) {
                return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
            }
        }
        if (fields["device_id"] != state.deviceId || fields["tenant_id"] != state.tenantId) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (fields["request_nonce"] != requestNonce || fields["request_id"] != requestId) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (fields["outcome"] != "TEST_REQUEST_ACCEPTED") {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (fields["financial_execution"] != "false" || fields["processor_dispatched"] != "false") {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (!fields["attestation_trust_tier"].equals(state.attestationTrustTier, ignoreCase = true)) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        val expires = fields["expires_at_epoch_ms"]?.toLongOrNull()
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        if (clockEpochMs() >= expires) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_EXPIRED)
        }
        val expectedHash = PdsEnrollmentBindingCore.sha256Hex(canonical(fields))
        if (!expectedHash.equals(fields["quasar_binding_sha256"], ignoreCase = true)) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        return try {
            val spki = signer.publicKeySpkiB64()
            val signed = signer.signPayload(canonical(fields).toByteArray(StandardCharsets.UTF_8))
            PdsEnrollmentBindingCore.Result.Bound(fields, signed, spki)
        } catch (_: Exception) {
            PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        }
    }

    companion object {
        const val PATH_SUBMIT = "/api/v1/device/pds/engineering-test-transaction"
        const val PATH_STATUS = "/api/v1/device/pds/engineering-test-transaction/status"
        private val NONCE = Regex("^[A-Za-z0-9_-]{22,128}$")
        private val REQUEST_ID = Regex("^[A-Za-z0-9_-]{8,96}$")
        private val REQUIRED = listOf(
            "binding_version", "device_id", "tenant_id", "request_id", "amount_minor", "currency",
            "outcome", "financial_execution", "processor_dispatched", "attestation_trust_tier",
            "lifecycle_state", "correlation_id", "issued_at_epoch_ms", "expires_at_epoch_ms",
            "request_nonce", "quasar_binding_sha256",
        )

        fun canonical(f: Map<String, String>): String = listOf(
            "pds-engineering-test-v1",
            "binding_version=${f["binding_version"]}",
            "device_id=${f["device_id"]}",
            "tenant_id=${f["tenant_id"]}",
            "request_id=${f["request_id"]}",
            "amount_minor=${f["amount_minor"]}",
            "currency=${f["currency"]}",
            "outcome=${f["outcome"]}",
            "financial_execution=${f["financial_execution"]}",
            "processor_dispatched=${f["processor_dispatched"]}",
            "attestation_trust_tier=${f["attestation_trust_tier"]}",
            "lifecycle_state=${f["lifecycle_state"]}",
            "correlation_id=${f["correlation_id"]}",
            "issued_at_epoch_ms=${f["issued_at_epoch_ms"]}",
            "expires_at_epoch_ms=${f["expires_at_epoch_ms"]}",
            "request_nonce=${f["request_nonce"]}",
        ).joinToString("\n")
    }
}
