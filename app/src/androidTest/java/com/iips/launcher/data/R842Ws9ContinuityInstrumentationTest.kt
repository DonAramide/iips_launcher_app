package com.iips.launcher.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec

@RunWith(AndroidJUnit4::class)
class R842Ws9ContinuityInstrumentationTest {
    @Test
    fun disposableKeystoreChallengeAndEnrollmentFixtureSurvive() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val alias = "r842_ws9_pds_disposable"
        val challenge = "r842-ws9-pds-challenge".toByteArray(Charsets.UTF_8)
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(alias)) {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            generator.initialize(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            generator.generateKeyPair()
        }
        val publicKey = ks.getCertificate(alias).publicKey
        val fingerprint = sha256(publicKey.encoded)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(ks.getKey(alias, null) as java.security.PrivateKey)
        signer.update(challenge)
        val signature = signer.sign()
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(publicKey)
        verifier.update(challenge)
        assertTrue(verifier.verify(signature))

        val storeFile = File(context.filesDir, "r842-enrollment-fixture.state")
        val store = PdsEnrollmentStateStore(storeFile)
        if (store.current() == null) {
            store.persistEnrollment(
                PdsEnrollmentStateStore.EnrollmentState(
                    deviceId = "00000000-0000-4000-8000-r842pds001",
                    deviceIdentityRef = "r842-disposable-identity",
                    deviceKeyId = alias,
                    tenantId = "00000000-0000-4000-8000-r842tenant",
                    keyVersion = 1,
                    publicKeyFingerprintSha256 = fingerprint,
                    lifecycleState = "REGISTERED",
                    attestationTrustTier = "SOFTWARE",
                    allowedCapabilities = listOf("status"),
                    allowedCommands = emptyList(),
                    enrolledAtIso = "2026-12-26T00:00:00Z",
                    lastAppliedManifestVersion = 0,
                    lastAppliedManifestId = null,
                    lastAppliedManifestJwsSha256 = null,
                    pdsEnrollmentComplete = true,
                    mdmRegistrationComplete = true,
                ),
            )
        }
        val current = store.current()
        assertEquals("REGISTERED", current?.lifecycleState)
        assertEquals(true, current?.pdsEnrollmentComplete)
        val marker = File(context.cacheDir, "r842-ws9-pds-continuity.txt")
        val previous = if (marker.isFile) marker.readText() else ""
        if (previous.isNotBlank()) {
            val previousFingerprint = previous.substringAfter("fingerprint=").substringBefore(" ")
            assertEquals(previousFingerprint, fingerprint)
            assertEquals(previousFingerprint, current?.publicKeyFingerprintSha256)
        }
        marker.writeText("alias=$alias fingerprint=$fingerprint fixtureSha=${sha256(storeFile.readBytes())} challengeVerified=true")
    }

    private fun sha256(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
