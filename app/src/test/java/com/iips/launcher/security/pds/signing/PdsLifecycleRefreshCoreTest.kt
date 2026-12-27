package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsCanonicalCommandEnvelope
import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.security.pds.PdsHardwareBackingClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class PdsLifecycleRefreshCoreTest {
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

    private fun store(signer: PdsDeviceKeySigner, lifecycle: String = "REGISTERED"): PdsEnrollmentStateStore {
        val file = File.createTempFile("pds-lifecycle", ".state")
        file.delete()
        file.deleteOnExit()
        val store = PdsEnrollmentStateStore(file)
        store.persistEnrollment(
            PdsEnrollmentStateStore.EnrollmentState(
                deviceId = deviceId,
                deviceIdentityRef = "devid:lab:k3",
                deviceKeyId = "devkey-7d1f3c2a-v3",
                tenantId = tenantId,
                keyVersion = 3,
                publicKeyFingerprintSha256 = signer.publicKeyFingerprintSha256(),
                lifecycleState = lifecycle,
                attestationTrustTier = "software",
                allowedCapabilities = listOf("DEVICE_HEARTBEAT"),
                allowedCommands = listOf("PING"),
                enrolledAtIso = "2026-12-01T00:00:00Z",
                lastAppliedManifestVersion = 0,
                lastAppliedManifestId = null,
                lastAppliedManifestJwsSha256 = null,
                pdsEnrollmentComplete = true,
            ),
        )
        return store
    }

    private fun refreshJson(
        lifecycle: String = "ACTIVE",
        trust: String = "software",
        capabilities: String = "DEVICE_HEARTBEAT,COMMAND_EXECUTION",
        stateVersion: String = "3",
        responseNonce: String = nonce,
        expires: Long = nowMs + 60_000,
    ): String {
        val fields = mapOf(
            "binding_version" to "1",
            "device_id" to deviceId,
            "tenant_id" to tenantId,
            "enrollment_identity" to "devid:lab:k3",
            "key_id" to "devkey-7d1f3c2a-v3",
            "key_version" to "3",
            "attestation_trust_tier" to trust,
            "lifecycle_state" to lifecycle,
            "allowed_capabilities" to capabilities,
            "allowed_commands" to "PING,POLICY_SYNC",
            "state_version" to stateVersion,
            "issued_at_epoch_ms" to nowMs.toString(),
            "expires_at_epoch_ms" to expires.toString(),
            "request_nonce" to responseNonce,
        )
        val hash = PdsEnrollmentBindingCore.sha256Hex(PdsLifecycleRefreshCore.canonical(fields))
        return """{"binding_version":1,"device_id":"$deviceId","tenant_id":"$tenantId","enrollment_identity":"devid:lab:k3","key_id":"devkey-7d1f3c2a-v3","key_version":3,"attestation_trust_tier":"$trust","lifecycle_state":"$lifecycle","allowed_capabilities":"$capabilities","allowed_commands":"PING,POLICY_SYNC","state_version":$stateVersion,"issued_at_epoch_ms":$nowMs,"expires_at_epoch_ms":$expires,"request_nonce":"$responseNonce","quasar_binding_sha256":"$hash"}"""
    }

    @Test
    fun registeredDeviceCanRefreshToActiveWithoutTrustPromotion() {
        val signer = SoftwareSigner(p256())
        val store = store(signer)
        var body = refreshJson()
        val core = PdsLifecycleRefreshCore(
            storeProvider = { store },
            signer = signer,
            fetcher = { _, _, _, _ -> PdsEnrollmentBindingCore.FetchResult(200, body) },
            clockEpochMs = { nowMs },
        )
        val bound = core.refresh(nonce) as PdsEnrollmentBindingCore.Result.Bound
        assertEquals("ACTIVE", bound.fields["lifecycle_state"])
        assertEquals("ACTIVE", store.current()!!.lifecycleState)
        assertEquals("software", store.current()!!.attestationTrustTier)
        assertEquals(3L, store.current()!!.lifecycleStateVersion)
        assertTrue(store.current()!!.allowedCapabilities.none { it == "POS_TERMINAL_API" || it == "EE_BINDING" })

        body = refreshJson(trust = "hardware")
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED,
            (core.refresh(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
        body = refreshJson(capabilities = "DEVICE_HEARTBEAT,POS_TERMINAL_API")
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED,
            (core.refresh(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
        body = refreshJson(stateVersion = "1")
        assertEquals(
            PdsEnrollmentBindingCore.STATUS_BINDING_REJECTED,
            (core.refresh(nonce) as PdsEnrollmentBindingCore.Result.Refused).status,
        )
    }
}
