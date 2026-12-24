package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsCanonicalCommandEnvelope
import com.iips.launcher.security.pds.PdsCommandVerifier
import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.security.pds.PdsHardwareBackingClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class PdsEnrollmentBindingCoreTest {
    private val nowMs = 1_798_000_000_000L
    private val nonce = "q3V4mJ0pS8lW2cRZ1yT7uA6bN9eK5hXoD4fG0iL3sPw"
    private val deviceId = "7d1f3c2a-5b6e-4f80-9a1b-2c3d4e5f6a7b"
    private val tenantId = "tenant-lab"

    private class SoftwareSigner(val pair: KeyPair) : PdsDeviceKeySigner {
        override fun keyAlias() = "pds_device_key_v1"
        override fun publicKeySpkiB64(): String = Base64.getEncoder().encodeToString(pair.public.encoded)
        override fun publicKeyFingerprintSha256(): String =
            PdsEnrollmentCrypto.publicKeyFingerprintSha256(pair.public.encoded)
        override fun signPayload(payloadBytes: ByteArray): String {
            val s = Signature.getInstance("SHA256withECDSA")
            s.initSign(pair.private)
            s.update(payloadBytes)
            return PdsCanonicalCommandEnvelope.toBase64Url(s.sign())
        }
        override fun attestationChainB64(): List<String> = emptyList()
        override fun isStrongBoxBacked() = false
        override fun isHardwareBacked() = false
        override fun inspectHardwareBacking() = PdsHardwareBackingClassifier.classify(
            alias = keyAlias(), apiLevel = 26, isInsideSecureHardware = false,
            securityLevelApi31 = PdsHardwareBackingClassifier.SECURITY_LEVEL_SOFTWARE, aliasPresent = true,
        )
        override fun exportPrivateKeyBytes(): ByteArray = throw UnsupportedOperationException()
    }

    private fun p256(): KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun state(signer: PdsDeviceKeySigner, lifecycle: String = "ACTIVE") =
        PdsEnrollmentStateStore.EnrollmentState(
            deviceId = deviceId,
            deviceIdentityRef = "ref",
            deviceKeyId = "devkey-7d1f3c2a-v3",
            tenantId = tenantId,
            keyVersion = 3,
            publicKeyFingerprintSha256 = signer.publicKeyFingerprintSha256(),
            lifecycleState = lifecycle,
            attestationTrustTier = "hardware",
            allowedCapabilities = emptyList(),
            allowedCommands = emptyList(),
            enrolledAtIso = "2026-12-01T00:00:00Z",
            lastAppliedManifestVersion = 0,
            lastAppliedManifestId = null,
            lastAppliedManifestJwsSha256 = null,
            pdsEnrollmentComplete = true,
        )

    private fun enrollmentJson(
        serial: String = "HE8558H000567",
        tenant: String = tenantId,
        keyId: String = "devkey-7d1f3c2a-v3",
        keyVersion: String = "3",
        lifecycle: String = "ACTIVE",
        expires: Long = nowMs + 60_000,
        responseNonce: String = nonce,
    ): String {
        val fields = mapOf(
            "binding_version" to "1",
            "device_id" to deviceId,
            "tenant_id" to tenant,
            "hardware_serial" to serial,
            "enrollment_identity" to "devid:lab:k3",
            "lifecycle_state" to lifecycle,
            "key_id" to keyId,
            "key_version" to keyVersion,
            "issued_at_epoch_ms" to nowMs.toString(),
            "expires_at_epoch_ms" to expires.toString(),
            "request_nonce" to responseNonce,
        )
        val hash = PdsEnrollmentBindingCore.sha256Hex(PdsEnrollmentBindingCore.canonicalEnrollment(fields))
        return """{"binding_version":1,"device_id":"$deviceId","tenant_id":"$tenant","hardware_serial":"$serial","enrollment_identity":"devid:lab:k3","lifecycle_state":"$lifecycle","key_id":"$keyId","key_version":$keyVersion,"issued_at_epoch_ms":$nowMs,"expires_at_epoch_ms":$expires,"request_nonce":"$responseNonce","quasar_binding_sha256":"$hash"}"""
    }

    @Test
    fun signsVerifiedEnrollmentBindingAndRefusesSubstitutionReplayAndStaleState() {
        val signer = SoftwareSigner(p256())
        var body = enrollmentJson()
        val core = PdsEnrollmentBindingCore(
            enrollmentState = { state(signer) },
            signer = signer,
            fetcher = { _, _, _, _ -> PdsEnrollmentBindingCore.FetchResult(200, body) },
            clockEpochMs = { nowMs },
        )
        val bound = core.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Bound
        assertEquals("HE8558H000567", bound.fields["hardware_serial"])
        val pub = PdsCommandVerifier.decodeEcPublicKey(bound.publicKeySpkiB64)
        assertTrue(
            PdsEnrollmentCrypto.verifyDeviceSignature(
                pub,
                PdsEnrollmentBindingCore.canonicalEnrollment(bound.fields).toByteArray(),
                bound.signatureB64Url,
            ),
        )

        body = enrollmentJson(tenant = "other-tenant")
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_TENANT_MISMATCH,
            (core.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
        body = enrollmentJson(keyVersion = "4")
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_KEY_MISMATCH,
            (core.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
        body = enrollmentJson(expires = nowMs - 1)
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_BINDING_EXPIRED,
            (core.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
        body = enrollmentJson(responseNonce = "aaaaaaaaaaaaaaaaaaaaaa")
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED,
            (core.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )

        val stale = PdsEnrollmentBindingCore(
            enrollmentState = { state(signer, lifecycle = "LOCKED") },
            signer = signer,
            fetcher = { _, _, _, _ -> PdsEnrollmentBindingCore.FetchResult(200, enrollmentJson()) },
            clockEpochMs = { nowMs },
        )
        assertEquals(
            PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE,
            (stale.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
    }

    @Test
    fun missingQuasarBindingIsUnavailable() {
        val signer = SoftwareSigner(p256())
        val core = PdsEnrollmentBindingCore(
            enrollmentState = { state(signer) },
            signer = signer,
            fetcher = { _, _, _, _ -> PdsEnrollmentBindingCore.FetchResult(404, null) },
            clockEpochMs = { nowMs },
        )
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_BINDING_UNAVAILABLE,
            (core.enrollmentBinding(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
    }
}
