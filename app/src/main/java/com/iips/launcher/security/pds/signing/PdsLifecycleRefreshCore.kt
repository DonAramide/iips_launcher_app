package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import java.nio.charset.StandardCharsets

/**
 * Authenticated post-enrollment lifecycle synchronization.
 * REGISTERED devices may discover hosted ACTIVE without already being ACTIVE.
 * Trust tier and device key identity are immutable on this path.
 */
class PdsLifecycleRefreshCore(
    private val storeProvider: () -> PdsEnrollmentStateStore,
    private val signer: PdsDeviceKeySigner,
    private val fetcher: PdsEnrollmentBindingCore.QuasarBindingFetcher,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
) {
    fun refresh(requestNonce: String): PdsEnrollmentBindingCore.Result {
        if (!NONCE.matches(requestNonce)) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_REQUEST_REJECTED)
        }
        val store = try {
            storeProvider()
        } catch (_: Exception) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_INTERNAL_ERROR)
        }
        val state = try {
            store.current()
        } catch (_: Exception) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_INTERNAL_ERROR)
        } ?: return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_NOT_ENROLLED)
        if (!state.pdsEnrollmentComplete || state.deviceId.isBlank() || state.deviceKeyId.isBlank()) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_NOT_ENROLLED)
        }
        if (!state.canAuthenticate()) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE)
        }
        val fingerprint = runCatching { signer.publicKeyFingerprintSha256() }.getOrNull()
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        if (!fingerprint.equals(state.publicKeyFingerprintSha256.trim(), ignoreCase = true)) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsSigningContract.STATUS_KEY_STATE_INCONSISTENT)
        }

        val body = """{"device_id":"${state.deviceId}","tenant_id":"${state.tenantId}","nonce":"$requestNonce"}"""
            .toByteArray(StandardCharsets.UTF_8)
        val timestampSec = Math.floorDiv(clockEpochMs(), 1000L)
        val transcript = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = "POST",
                path = PATH_LIFECYCLE_REFRESH,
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
        val fetched = runCatching { fetcher.fetch(PATH_LIFECYCLE_REFRESH, body, state.deviceId, header) }.getOrNull()
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_UNAVAILABLE)
        if (fetched.httpStatus !in 200..299 || fetched.body.isNullOrBlank()) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_UNAVAILABLE)
        }
        val fields = PdsEnrollmentBindingCore.parseFlatJson(PdsEnrollmentBindingCore.unwrapEnvelope(fetched.body))
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        for (key in REQUIRED) {
            val value = fields[key]
            if (value == null || (key != "allowed_capabilities" && key != "allowed_commands" && value.isBlank())) {
                return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
            }
        }
        if (fields["device_id"] != state.deviceId) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (fields["tenant_id"] != state.tenantId) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_TENANT_MISMATCH)
        }
        if (fields["request_nonce"] != requestNonce) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (fields["enrollment_identity"] != state.deviceIdentityRef) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        if (fields["key_id"] != state.deviceKeyId || fields["key_version"] != state.keyVersion.toString()) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_KEY_MISMATCH)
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
        val stateVersion = fields["state_version"]?.toLongOrNull()
            ?: return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        if (stateVersion < state.lifecycleStateVersion) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        val capabilities = split(fields["allowed_capabilities"])
        val software = state.attestationTrustTier.lowercase() !in setOf("hardware", "hardware_relaxed")
        if (software && capabilities.any { it == "EE_BINDING" || it == "POS_TERMINAL_API" }) {
            return PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
        return try {
            store.applyLifecycleRefresh(
                lifecycleState = fields.getValue("lifecycle_state"),
                allowedCapabilities = capabilities,
                allowedCommands = split(fields["allowed_commands"]),
                stateVersion = stateVersion,
                trustTier = fields.getValue("attestation_trust_tier"),
            )
            val spki = signer.publicKeySpkiB64()
            val signed = signer.signPayload(canonical(fields).toByteArray(StandardCharsets.UTF_8))
            PdsEnrollmentBindingCore.Result.Bound(fields, signed, spki)
        } catch (_: Exception) {
            PdsEnrollmentBindingCore.Result.Refused(PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED)
        }
    }

    companion object {
        const val PATH_LIFECYCLE_REFRESH = "/api/v1/device/pds/lifecycle-refresh"
        private val NONCE = Regex("^[A-Za-z0-9_-]{22,128}$")
        private val REQUIRED = listOf(
            "binding_version", "device_id", "tenant_id", "enrollment_identity", "key_id", "key_version",
            "attestation_trust_tier", "lifecycle_state", "allowed_capabilities", "allowed_commands",
            "state_version", "issued_at_epoch_ms", "expires_at_epoch_ms", "request_nonce",
            "quasar_binding_sha256",
        )

        fun canonical(f: Map<String, String>): String = listOf(
            "pds-lifecycle-refresh-v1",
            "binding_version=${f["binding_version"]}",
            "device_id=${f["device_id"]}",
            "tenant_id=${f["tenant_id"]}",
            "enrollment_identity=${f["enrollment_identity"]}",
            "key_id=${f["key_id"]}",
            "key_version=${f["key_version"]}",
            "attestation_trust_tier=${f["attestation_trust_tier"]}",
            "lifecycle_state=${f["lifecycle_state"]}",
            "allowed_capabilities=${f["allowed_capabilities"]}",
            "allowed_commands=${f["allowed_commands"]}",
            "state_version=${f["state_version"]}",
            "issued_at_epoch_ms=${f["issued_at_epoch_ms"]}",
            "expires_at_epoch_ms=${f["expires_at_epoch_ms"]}",
            "request_nonce=${f["request_nonce"]}",
        ).joinToString("\n")

        private fun split(raw: String?): List<String> =
            raw.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
