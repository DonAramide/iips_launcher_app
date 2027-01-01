package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsCanonicalCommandEnvelope
import com.iips.launcher.security.pds.PdsCommandVerifier
import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.security.pds.PdsHardwareBackingClassifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class PdsCardRequestSigningCoreTest {

    private val nowMs = 1_798_000_000_000L
    private val nowSec = nowMs / 1000
    private val bodyHash = PdsEnrollmentCrypto.sha256Hex("{\"amount_minor\":1500}".toByteArray())

    private class SoftwareSigner(val pair: KeyPair) : PdsDeviceKeySigner {
        var exportAttempted = false
        var signCalls = 0
        var failSign = false
        override fun keyAlias() = "pds_device_key_v1"
        override fun publicKeySpkiB64(): String = Base64.getEncoder().encodeToString(pair.public.encoded)
        override fun publicKeyFingerprintSha256(): String =
            PdsEnrollmentCrypto.publicKeyFingerprintSha256(pair.public.encoded)
        override fun signPayload(payloadBytes: ByteArray): String {
            signCalls++
            if (failSign) throw IllegalStateException("keystore locked")
            val s = Signature.getInstance("SHA256withECDSA")
            s.initSign(pair.private)
            s.update(payloadBytes)
            return PdsCanonicalCommandEnvelope.toBase64Url(s.sign())
        }
        override fun attestationChainB64(): List<String> = emptyList()
        override fun isStrongBoxBacked() = false
        override fun isHardwareBacked() = false
        override fun inspectHardwareBacking() = PdsHardwareBackingClassifier.classify(
            alias = keyAlias(),
            apiLevel = 26,
            isInsideSecureHardware = false,
            securityLevelApi31 = PdsHardwareBackingClassifier.SECURITY_LEVEL_SOFTWARE,
            aliasPresent = true
        )
        override fun exportPrivateKeyBytes(): ByteArray {
            exportAttempted = true
            throw UnsupportedOperationException("non-exportable")
        }
    }

    private fun p256(): KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun state(
        signer: PdsDeviceKeySigner,
        lifecycle: String = "ACTIVE",
        keyId: String = "devkey-7d1f3c2a-v3",
        keyVersion: Long = 3,
        complete: Boolean = true,
        fingerprint: String = signer.publicKeyFingerprintSha256(),
    ) = PdsEnrollmentStateStore.EnrollmentState(
        deviceId = "7d1f3c2a-5b6e-4f80-9a1b-2c3d4e5f6a7b",
        deviceIdentityRef = "ref",
        deviceKeyId = keyId,
        tenantId = "tenant-lab",
        keyVersion = keyVersion,
        publicKeyFingerprintSha256 = fingerprint,
        lifecycleState = lifecycle,
        attestationTrustTier = "SOFTWARE",
        allowedCapabilities = emptyList(),
        allowedCommands = emptyList(),
        enrolledAtIso = "2026-12-01T00:00:00Z",
        lastAppliedManifestVersion = 0,
        lastAppliedManifestId = null,
        lastAppliedManifestJwsSha256 = null,
        pdsEnrollmentComplete = complete,
    )

    private fun request(
        route: String = "card_transaction",
        path: String = "/api/v1/pos/card-transaction",
        method: String = "POST",
        query: String = "",
        hash: String = bodyHash,
        ts: Long = nowSec,
        nonce: String = "q3V4mJ0pS8lW2cRZ1yT7uA6bN9eK5hXoD4fG0iL3sPw",
    ) = PdsCardRequestSigningCore.Request(route, method, path, query, hash, ts, nonce)

    private fun core(
        signer: SoftwareSigner,
        st: () -> PdsEnrollmentStateStore.EnrollmentState? = { state(signer) },
    ) = PdsCardRequestSigningCore(enrollmentState = st, signer = signer, clockEpochMs = { nowMs })

    private fun refused(r: PdsCardRequestSigningCore.Result) =
        (r as PdsCardRequestSigningCore.Result.Refused).status

    @Test
    fun signsQuasarTranscriptWithEnrolledIdentity() {
        val signer = SoftwareSigner(p256())
        val r = core(signer).sign(request()) as PdsCardRequestSigningCore.Result.Signed
        assertEquals("7d1f3c2a-5b6e-4f80-9a1b-2c3d4e5f6a7b", r.deviceId)
        assertEquals("devkey-7d1f3c2a-v3", r.keyId)
        assertEquals(3L, r.keyVersion)
        assertEquals(signer.publicKeySpkiB64(), r.publicKeySpkiB64)

        val transcript = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = "POST",
                path = "/api/v1/pos/card-transaction",
                bodyBytes = "{\"amount_minor\":1500}".toByteArray(),
                deviceId = r.deviceId,
                keyId = r.keyId,
                timestampSec = nowSec,
                nonce = "q3V4mJ0pS8lW2cRZ1yT7uA6bN9eK5hXoD4fG0iL3sPw",
            )
        )
        val pub = PdsCommandVerifier.decodeEcPublicKey(r.publicKeySpkiB64)
        assertTrue(PdsEnrollmentCrypto.verifyDeviceSignature(pub, transcript, r.signatureB64Url))
        assertFalse(signer.exportAttempted)
    }

    @Test
    fun bodyHashTranscriptMatchesFullBodyTranscriptAndGoldenVector() {
        val suite = loadJson("pds-phase-1c-enrollment-manifest-vectors.v1.json")
        @Suppress("UNCHECKED_CAST")
        val req = suite["requestSignatureSample"] as Map<String, Any?>
        val fromBody = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = req["method"] as String,
                path = req["path"] as String,
                canonicalQuery = req["canonicalQuery"] as String,
                deviceId = req["deviceId"] as String,
                keyId = req["deviceKeyId"] as String,
                timestampSec = req["timestampSec"] as Long,
                nonce = req["nonce"] as String,
            )
        )
        val fromHash = PdsEnrollmentCrypto.buildDeviceRequestSigningBytesFromBodyHash(
            method = req["method"] as String,
            path = req["path"] as String,
            canonicalQuery = req["canonicalQuery"] as String,
            bodySha256Hex = PdsEnrollmentCrypto.sha256Hex(ByteArray(0)),
            deviceId = req["deviceId"] as String,
            keyId = req["deviceKeyId"] as String,
            timestampSec = req["timestampSec"] as Long,
            nonce = req["nonce"] as String,
        )
        assertTrue(fromBody.contentEquals(fromHash))
        req["canonicalUtf8"]?.let { assertEquals(it as String, String(fromHash, StandardCharsets.UTF_8)) }
    }

    @Test
    fun typescriptVectorsVerifyWithBodyHashTranscript() {
        val suite = loadJson("g5-ts-to-kotlin.v1.json")
        val pub = PdsCommandVerifier.decodeEcPublicKey(suite["publicKeySpkiB64"] as String)
        val wrong = PdsCommandVerifier.decodeEcPublicKey(suite["wrongPublicKeySpkiB64"] as String)
        @Suppress("UNCHECKED_CAST")
        val cases = suite["cases"] as List<Map<String, Any?>>
        assertEquals(4, cases.size)
        for (c in cases) {
            val body = Base64.getDecoder().decode(c["bodyB64"] as String)
            assertEquals(c["bodySha256Hex"], PdsEnrollmentCrypto.sha256Hex(body))
            val bytes = PdsEnrollmentCrypto.buildDeviceRequestSigningBytesFromBodyHash(
                method = c["method"] as String,
                path = c["path"] as String,
                canonicalQuery = c["canonicalQuery"] as String,
                bodySha256Hex = c["bodySha256Hex"] as String,
                deviceId = c["deviceId"] as String,
                keyId = c["keyId"] as String,
                timestampSec = (c["timestampSec"] as Number).toLong(),
                nonce = c["nonce"] as String,
            )
            assertEquals(c["id"] as String, c["canonicalUtf8"], String(bytes, StandardCharsets.UTF_8))
            assertTrue(c["id"] as String, PdsEnrollmentCrypto.verifyDeviceSignature(pub, bytes, c["signatureDerB64Url"] as String))
            assertFalse(PdsEnrollmentCrypto.verifyDeviceSignature(wrong, bytes, c["signatureDerB64Url"] as String))
        }
    }

    @Test
    fun allowsEveryG5CardAndReadPath() {
        val allowed = listOf(
            "card_transaction" to "/api/v1/pos/card-transaction",
            "iso_exchange" to "/api/v1/pos/iso8583/exchange",
            "icc_create" to "/api/v1/pos/icc-data",
            "icc_invalidate" to "/api/v1/pos/icc-data/0b6c2b9e-3f6a-4c1d-8e2f-9a8b7c6d5e4f/invalidate",
            "mpos_backup" to "/api/v1/pos/transactionFromMpos",
            "intellifin_terminal" to "/api/v1/pos/intellifin/prep",
            "intellifin_terminal" to "/api/v1/pos/intellifin/callhome",
            "card_status" to "/api/v1/pos/card-transaction/status",
            "transaction_events" to "/api/v1/pos/transaction-events",
            "recovery_discover" to "/api/v1/pos/recovery/discover",
            "recovery_status" to "/api/v1/pos/recovery/status",
        )
        for ((route, path) in allowed) assertTrue(path, PdsCardRequestSigningCore.pathAllowed(route, path))
    }

    @Test
    fun isNotAGeneralSigningOracle() {
        val signer = SoftwareSigner(p256())
        val c = core(signer)
        val rejected = listOf(
            request(path = "/api/v1/device/pds/manifest"),
            request(route = "admin", path = "/api/v1/admin/devices"),
            request(route = "iso_exchange", path = "/api/v1/pos/card-transaction"),
            request(path = "/api/v1/pos/card-transaction/"),
            request(path = "/api/v1/pos/card-transaction?x=1"),
            request(route = "icc_invalidate", path = "/api/v1/pos/icc-data/not-a-uuid/invalidate"),
            request(route = "icc_invalidate", path = "/api/v1/pos/icc-data/0B6C2B9E-3F6A-4C1D-8E2F-9A8B7C6D5E4F/invalidate"),
            request(route = "icc_invalidate", path = "/api/v1/pos/icc-data/../../x/invalidate"),
            request(method = "GET"),
            request(method = "post"),
            request(query = "a=1"),
            request(hash = bodyHash.uppercase()),
            request(hash = bodyHash.substring(1)),
            request(nonce = "short-nonce"),
            request(nonce = "q3V4mJ0pS8lW2cRZ1yT7uA6bN9eK5hXoD4fG0iL3s+w"),
            request(ts = 0),
        )
        for (r in rejected) assertEquals(r.toString(), PdsSigningContract.STATUS_REQUEST_REJECTED, refused(c.sign(r)))
        assertEquals(0, signer.signCalls)
    }

    @Test
    fun refusesTimestampOutsideClockWindow() {
        val signer = SoftwareSigner(p256())
        val c = core(signer)
        assertEquals(PdsSigningContract.STATUS_CLOCK_SKEW, refused(c.sign(request(ts = nowSec - 31, nonce = "a".repeat(43)))))
        assertEquals(PdsSigningContract.STATUS_CLOCK_SKEW, refused(c.sign(request(ts = nowSec + 31, nonce = "b".repeat(43)))))
        assertTrue(c.sign(request(ts = nowSec + 30, nonce = "c".repeat(43))) is PdsCardRequestSigningCore.Result.Signed)
    }

    @Test
    fun neverSignsTheSameNonceTwice() {
        val signer = SoftwareSigner(p256())
        val c = core(signer)
        assertTrue(c.sign(request()) is PdsCardRequestSigningCore.Result.Signed)
        assertEquals(PdsSigningContract.STATUS_NONCE_REUSED, refused(c.sign(request())))
        assertEquals(PdsSigningContract.STATUS_NONCE_REUSED, refused(c.sign(request(route = "iso_exchange", path = "/api/v1/pos/iso8583/exchange"))))
        assertEquals(1, signer.signCalls)
    }

    @Test
    fun nonceLedgerCapacityFailsClosed() {
        val signer = SoftwareSigner(p256())
        val c = PdsCardRequestSigningCore({ state(signer) }, signer, { nowMs }, maxRetainedNonces = 2)
        assertTrue(c.sign(request(nonce = "a".repeat(43))) is PdsCardRequestSigningCore.Result.Signed)
        assertTrue(c.sign(request(nonce = "b".repeat(43))) is PdsCardRequestSigningCore.Result.Signed)
        assertEquals(PdsSigningContract.STATUS_CAPACITY, refused(c.sign(request(nonce = "c".repeat(43)))))
    }

    @Test
    fun onlyActiveIdentitySigns() {
        val signer = SoftwareSigner(p256())
        for (lc in listOf("REGISTERED", "LOCKED", "SUSPENDED", "REVOKED", "RETIRED")) {
            val c = core(signer) { state(signer, lifecycle = lc) }
            assertEquals(lc, PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE, refused(c.sign(request())))
            assertEquals(lc, c.identity().lifecycleState)
        }
        assertEquals(0, signer.signCalls)
    }

    @Test
    fun notEnrolledOrUnreadableStateRefuses() {
        val signer = SoftwareSigner(p256())
        assertEquals(PdsSigningContract.STATUS_NOT_ENROLLED, refused(core(signer) { null }.sign(request())))
        assertEquals(PdsSigningContract.STATUS_NOT_ENROLLED, refused(core(signer) { state(signer, complete = false) }.sign(request())))
        assertEquals(PdsSigningContract.STATUS_NOT_ENROLLED, refused(core(signer) { state(signer, keyId = "") }.sign(request())))
        assertEquals(
            PdsSigningContract.STATUS_INTERNAL_ERROR,
            refused(core(signer) { throw IllegalStateException("integrity") }.sign(request())),
        )
        assertEquals(PdsSigningContract.STATUS_NOT_ENROLLED, core(signer) { null }.identity().status)
    }

    @Test
    fun keystoreKeyNotMatchingEnrolledFingerprintRefuses() {
        val enrolled = SoftwareSigner(p256())
        val replaced = SoftwareSigner(p256())
        val c = core(replaced) { state(enrolled) }
        assertEquals(PdsSigningContract.STATUS_KEY_STATE_INCONSISTENT, refused(c.sign(request())))
        assertEquals(PdsSigningContract.STATUS_KEY_STATE_INCONSISTENT, c.identity().status)
        assertEquals(0, replaced.signCalls)
    }

    @Test
    fun keystoreSignFailureIsKeyUnavailable() {
        val signer = SoftwareSigner(p256()).apply { failSign = true }
        assertEquals(PdsSigningContract.STATUS_KEY_UNAVAILABLE, refused(core(signer).sign(request())))
    }

    @Test
    fun rotationUsesNewlyEnrolledKidAndKey() {
        val oldSigner = SoftwareSigner(p256())
        val newSigner = SoftwareSigner(p256())
        var current: Pair<SoftwareSigner, PdsEnrollmentStateStore.EnrollmentState> = oldSigner to state(oldSigner)
        val delegating = object : PdsDeviceKeySigner by oldSigner {
            override fun publicKeySpkiB64() = current.first.publicKeySpkiB64()
            override fun publicKeyFingerprintSha256() = current.first.publicKeyFingerprintSha256()
            override fun signPayload(payloadBytes: ByteArray) = current.first.signPayload(payloadBytes)
        }
        val c = PdsCardRequestSigningCore({ current.second }, delegating, { nowMs })
        val first = c.sign(request(nonce = "a".repeat(43))) as PdsCardRequestSigningCore.Result.Signed
        current = newSigner to state(newSigner, keyId = "devkey-7d1f3c2a-v4", keyVersion = 4)
        val second = c.sign(request(nonce = "b".repeat(43))) as PdsCardRequestSigningCore.Result.Signed
        assertEquals("devkey-7d1f3c2a-v3", first.keyId)
        assertEquals("devkey-7d1f3c2a-v4", second.keyId)
        assertEquals(4L, second.keyVersion)
        assertEquals(newSigner.publicKeySpkiB64(), second.publicKeySpkiB64)
    }

    @Test
    fun identityReportsEnrolledValues() {
        val signer = SoftwareSigner(p256())
        val id = core(signer).identity()
        assertEquals(PdsSigningContract.STATUS_OK, id.status)
        assertEquals("7d1f3c2a-5b6e-4f80-9a1b-2c3d4e5f6a7b", id.deviceId)
        assertEquals("tenant-lab", id.tenantId)
        assertEquals("devkey-7d1f3c2a-v3", id.keyId)
        assertEquals("ACTIVE", id.lifecycleState)
        assertEquals(signer.publicKeySpkiB64(), id.publicKeySpkiB64)
    }

    @Suppress("UNCHECKED_CAST")
    private fun loadJson(name: String): Map<String, Any?> {
        val stream = javaClass.classLoader?.getResourceAsStream(name)
        val text = stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }
            ?: File("src/test/resources/$name").readText(StandardCharsets.UTF_8)
        return PdsCanonicalCommandEnvelope.parseJsonRejectingDuplicateKeys(text) as Map<String, Any?>
    }
}
