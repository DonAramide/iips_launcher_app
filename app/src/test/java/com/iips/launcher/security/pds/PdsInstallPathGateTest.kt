package com.iips.launcher.security.pds

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * Stage 6 install-path enforcement tests.
 *
 * Proves [PdsInstallPathGate] + [PdsEnrollmentCoordinator.applyVerifiedManifest]
 * reject unauthorized / tampered artifacts and only approve when the signed
 * SPEC-04 manifest binds device, tenant (organization), package and SHA-256.
 */
class PdsInstallPathGateTest {

    @Suppress("UNCHECKED_CAST")
    private fun loadSuite(): Map<String, Any?> {
        val stream = javaClass.classLoader?.getResourceAsStream(
            "pds-phase-1c-enrollment-manifest-vectors.v1.json"
        )
        val text = if (stream != null) {
            stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } else {
            File("src/test/resources/pds-phase-1c-enrollment-manifest-vectors.v1.json")
                .readText(StandardCharsets.UTF_8)
        }
        return PdsCanonicalCommandEnvelope.parseJsonRejectingDuplicateKeys(text) as Map<String, Any?>
    }

    private fun vector(id: String): Map<String, Any?> {
        val suite = loadSuite()
        @Suppress("UNCHECKED_CAST")
        val vectors = suite["manifestVectors"] as List<Map<String, Any?>>
        return vectors.first { it["id"] == id }
    }

    private fun seededHarness(
        tempDir: File,
        lastAcceptedManifestVersion: Long = 1L,
        deviceId: String = "550e8400-e29b-41d4-a716-446655440001",
        deviceIdentityRef: String = "devid:550e8400-e29b-41d4-a716-446655440001:k1:7407cfda3c990f2a",
        tenantId: String = "11111111-2222-3333-4444-555555555555",
        fileHasher: (File) -> String = { PdsInstallPathGate.hashFileSha256Hex(it) },
    ): Triple<PdsInstallPathGate, PdsEnrollmentStateStore, PdsManifestVerifier> {
        val suite = loadSuite()
        @Suppress("UNCHECKED_CAST")
        val keySetDist = suite["keySetDistribution"] as Map<String, Any?>
        val evalIso = suite["evaluationTimeIso"] as String
        val evalEpochSec = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(evalIso, "evaluationTimeIso")

        val verifier = PdsManifestVerifier()
        verifier.applySignedKeySetJws(keySetDist["keyset_jws"] as String, evalEpochSec)

        val store = PdsEnrollmentStateStore(File(tempDir, "pds_enrollment.state"))
        store.persistEnrollment(
            PdsEnrollmentStateStore.EnrollmentState(
                deviceId = deviceId,
                deviceIdentityRef = deviceIdentityRef,
                deviceKeyId = "devkey-550e8400-v1",
                tenantId = tenantId,
                keyVersion = 1L,
                publicKeyFingerprintSha256 = "7407cfda3c990f2a0c1031051aa8e26eb673bc3bb09b2da05378d071e6126fbf",
                lifecycleState = "ACTIVE",
                attestationTrustTier = "hardware_relaxed",
                allowedCapabilities = listOf("APK_LIFECYCLE_MANAGEMENT", "MANIFEST_PROVISIONING"),
                allowedCommands = listOf("INSTALL_APK", "PING"),
                enrolledAtIso = "2026-11-02T11:00:00Z",
                lastAppliedManifestVersion = lastAcceptedManifestVersion,
                lastAppliedManifestId = null,
                lastAppliedManifestJwsSha256 = null,
                pdsEnrollmentComplete = true,
                mdmRegistrationComplete = true,
            )
        )

        val coordinator = testCoordinator(
            signer = object : PdsDeviceKeySigner {
                override fun keyAlias() = "unused"
                override fun publicKeySpkiB64() = "unused"
                override fun publicKeyFingerprintSha256() = "unused"
                override fun signPayload(payloadBytes: ByteArray) = "unused"
                override fun attestationChainB64() = emptyList<String>()
                override fun isStrongBoxBacked() = false
                override fun isHardwareBacked() = false
                override fun inspectHardwareBacking() =
                    PdsHardwareBackingClassifier.classify(
                        alias = "unused",
                        apiLevel = 27,
                        isInsideSecureHardware = false,
                        securityLevelApi31 = PdsHardwareBackingClassifier.SECURITY_LEVEL_SOFTWARE,
                        aliasPresent = true,
                    )
                override fun exportPrivateKeyBytes() =
                    throw UnsupportedOperationException("non-exportable")
            },
            store = store,
            tempDir = tempDir,
            transport = object : PdsEnrollmentCoordinator.PdsEnrollmentTransport {
                override suspend fun requestChallenge(
                    enrollmentToken: String,
                    tenantId: String,
                    devicePublicKeySpkiB64: String?,
                    hardware: PdsEnrollmentCrypto.HardwareAttributes,
                ) = throw UnsupportedOperationException("unused")

                override suspend fun verifyEnrollment(
                    challengeId: String,
                    enrollmentToken: String,
                    tenantId: String,
                    devicePublicKeySpkiB64: String,
                    hardware: PdsEnrollmentCrypto.HardwareAttributes,
                    challengeSignatureB64Url: String,
                    attestation: PdsAttestationCollector.CollectedEvidence?,
                    recoveryNonce: String?,
                    recoverySignatureB64Url: String?,
                    claimedDeviceId: String?,
                ) = throw UnsupportedOperationException("unused")
            },
        )

        val gate = PdsInstallPathGate(verifier, coordinator, fileHasher)
        return Triple(gate, store, verifier)
    }

    private val goldenPdsSignerPin =
        "d001010101010101010101010101010101010101010101010101010101010101"
    private val labGateB1SignerPin =
        "daf21d20ea51b1ded2482a7ad86a611e3c49795c945d0a4a72063d6f4312d097"

    @Test
    fun `positive install path approves when manifest binds package and sha256`() {
        val tempDir = Files.createTempDirectory("pds-install-pos").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val expectedPkg = "com.dotroid.pds"
            val expectedSha =
                "c001010101010101010101010101010101010101010101010101010101010101"
            val (gate, store, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { expectedSha },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("lab-apk-bytes") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = expectedPkg,
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = vec["expectedVendor"] as String,
                nowEpochSeconds = now,
                archivePackageName = expectedPkg,
                actualSignerCertSha256Hex = listOf(goldenPdsSignerPin),
            )
            assertTrue(outcome.failureReason ?: "ok", outcome.approved)
            assertNotNull(outcome.approvedResult)
            assertEquals(expectedSha, outcome.approvedResult!!.binding.apkSha256Hex)
            assertEquals("approved_pds_version", outcome.approvedResult!!.binding.role)
            assertEquals("mfs-doc-pos-01", outcome.approvedResult!!.claims.manifestId)
            // applyVerifiedManifest persisted receipt metadata
            assertEquals(2L, store.current()!!.lastAppliedManifestVersion)
            assertEquals("mfs-doc-pos-01", store.current()!!.lastAppliedManifestId)
            assertNotNull(store.current()!!.lastAppliedManifestJwsSha256)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects missing manifest — no bypass`() {
        val tempDir = Files.createTempDirectory("pds-install-nomfs").toFile()
        try {
            val (gate, _, _) = seededHarness(tempDir)
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val outcome = gate.authorizeInstall(apk, "com.dotroid.pds", null)
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REQUIRED, outcome.failureCode)

            val blank = gate.authorizeInstall(apk, "com.dotroid.pds", "   ")
            assertFalse(blank.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REQUIRED, blank.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects wrong artifact hash`() {
        val tempDir = Files.createTempDirectory("pds-install-hash").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                // Real hasher over non-matching bytes → mismatch vs claim apk_sha256
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("wrong-bytes") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.ARTIFACT_HASH_MISMATCH, outcome.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects unauthorized package not listed in manifest`() {
        val tempDir = Files.createTempDirectory("pds-install-pkg").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { "c001010101010101010101010101010101010101010101010101010101010101" },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.evil.unauthorized",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.ARTIFACT_UNAUTHORIZED, outcome.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects wrong organization tenant binding`() {
        val tempDir = Files.createTempDirectory("pds-install-tenant").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                tenantId = "99999999-9999-9999-9999-999999999999",
                fileHasher = { "c001010101010101010101010101010101010101010101010101010101010101" },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REJECTED, outcome.failureCode)
            assertTrue(outcome.failureReason!!.contains("WRONG_TENANT"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects wrong device binding`() {
        val tempDir = Files.createTempDirectory("pds-install-device").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                deviceId = "00000000-0000-0000-0000-000000000099",
                fileHasher = { "c001010101010101010101010101010101010101010101010101010101010101" },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REJECTED, outcome.failureCode)
            assertTrue(outcome.failureReason!!.contains("WRONG_DEVICE"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects invalid signature`() {
        val tempDir = Files.createTempDirectory("pds-install-sig").toFile()
        try {
            val vec = vector("MFS-NEG-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { "c001010101010101010101010101010101010101010101010101010101010101" },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REJECTED, outcome.failureCode)
            assertTrue(outcome.failureReason!!.contains("SIG_INVALID"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects expired manifest`() {
        val tempDir = Files.createTempDirectory("pds-install-exp").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { "c001010101010101010101010101010101010101010101010101010101010101" },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            // Manifest expires 2026-11-03T12:00:00Z
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                    "2026-11-04T00:00:00Z",
                    "now",
                ),
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REJECTED, outcome.failureCode)
            assertTrue(outcome.failureReason!!.contains("EXPIRED"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects archive package mismatch`() {
        val tempDir = Files.createTempDirectory("pds-install-arch").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { "c001010101010101010101010101010101010101010101010101010101010101" },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
                archivePackageName = "com.other.package",
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.PACKAGE_MISMATCH, outcome.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `regression — hash-only path cannot authorize without manifest`() {
        val tempDir = Files.createTempDirectory("pds-install-reg").toFile()
        try {
            val (gate, _, _) = seededHarness(tempDir)
            val apk = File(tempDir, "payload.apk").apply { writeText("anything") }
            // Even if caller "knows" a hash, omitting JWS must fail closed.
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = null,
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.MANIFEST_REQUIRED, outcome.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `install-path integration — PackageInstallManager-shaped flow only proceeds when gate approves`() {
        val tempDir = Files.createTempDirectory("pds-install-orch").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val expectedSha =
                "c001010101010101010101010101010101010101010101010101010101010101"
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { expectedSha },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("lab") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )

            var silentInstallCalls = 0
            var failureCalls = 0

            fun orchestrate(manifestJws: String?): Boolean {
                // Mirrors PackageInstallManager decision points.
                if (manifestJws.isNullOrBlank()) {
                    failureCalls += 1
                    return false
                }
                val outcome = gate.authorizeInstall(
                    apkFile = apk,
                    expectedPackage = "com.dotroid.pds",
                    manifestJws = manifestJws,
                    expectedVendor = "topwise",
                    nowEpochSeconds = now,
                    archivePackageName = "com.dotroid.pds",
                    actualSignerCertSha256Hex = listOf(goldenPdsSignerPin),
                )
                if (!outcome.approved) {
                    failureCalls += 1
                    return false
                }
                silentInstallCalls += 1
                return true
            }

            assertFalse(orchestrate(null))
            assertFalse(orchestrate(""))
            assertEquals(0, silentInstallCalls)
            assertEquals(2, failureCalls)

            assertTrue(orchestrate(vec["manifestJws"] as String))
            assertEquals(1, silentInstallCalls)
            assertEquals(2, failureCalls)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects when APK signer cert does not match manifest pin — GateB1 policy`() {
        val tempDir = Files.createTempDirectory("pds-install-signer").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val expectedSha =
                "c001010101010101010101010101010101010101010101010101010101010101"
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { expectedSha },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            // Wrong signer (e.g. non-LAB Dotoid debug) vs golden pin in manifest
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
                actualSignerCertSha256Hex = listOf(
                    "7a9ff20ebd2839a25f65ffa4bfefa7081eba1076617ed4dd78cac2b768f1d32d",
                ),
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.SIGNER_MISMATCH, outcome.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects when archive signer fingerprints are unreadable`() {
        val tempDir = Files.createTempDirectory("pds-install-nosig").toFile()
        try {
            val vec = vector("MFS-POS-01")
            val expectedSha =
                "c001010101010101010101010101010101010101010101010101010101010101"
            val (gate, _, _) = seededHarness(
                tempDir = tempDir,
                lastAcceptedManifestVersion = vec["lastAcceptedManifestVersion"] as Long,
                fileHasher = { expectedSha },
            )
            val apk = File(tempDir, "payload.apk").apply { writeText("x") }
            val now = PdsCanonicalCommandEnvelope.parseUtcIsoSeconds(
                vec["verificationNowIso"] as String,
                "now",
            )
            val outcome = gate.authorizeInstall(
                apkFile = apk,
                expectedPackage = "com.dotroid.pds",
                manifestJws = vec["manifestJws"] as String,
                expectedVendor = "topwise",
                nowEpochSeconds = now,
                actualSignerCertSha256Hex = emptyList(),
            )
            assertFalse(outcome.approved)
            assertEquals(PdsInstallPathGate.FailureCode.SIGNER_UNREADABLE, outcome.failureCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    private fun claimsWithAppPocket(apps: List<Map<String, Any?>>) = PdsManifestVerifier.CanonicalManifestClaims(
        alg = "ES256",
        allowedCommandCapabilities = emptyList(),
        allowedDeviceCapabilities = emptyList(),
        approvedEeVersion = null,
        approvedPdsVersion = mapOf(
            "package_name" to "com.iips.dotroid",
            "apk_sha256" to "a".repeat(64),
            "signer_cert_sha256" to listOf("b".repeat(64)),
        ),
        approvedVendorAdapter = null,
        configurationRefs = emptyMap(),
        deviceId = "d",
        deviceIdentityRef = "r",
        expiresAt = "2026-12-21T00:00:00Z",
        institutionConfigRef = "cfg://x",
        issuedAt = "2026-12-20T00:00:00Z",
        keyId = "mfs-k",
        keySetVersion = 1L,
        manifestId = "mfs-doc-x",
        manifestVersion = 1L,
        protocolVersion = 1L,
        tenantId = "t",
        terminalAssignmentRef = null,
        approvedAppPocketApps = apps,
    )

    @Test
    fun `App Pocket entry resolves with its own role and exact version`() {
        val claims = claimsWithAppPocket(
            listOf(
                mapOf(
                    "package_name" to "com.iips.dotroid.lab.sacrificial",
                    "version_code" to 1L,
                    "apk_sha256" to "C".repeat(64),
                    "signer_cert_sha256" to listOf("D".repeat(64)),
                ),
            ),
        )
        val binding = PdsInstallPathGate.resolveAuthorizedArtifact(claims, "com.iips.dotroid.lab.sacrificial")
        assertNotNull(binding)
        assertEquals(PdsManifestVerifier.APP_POCKET_APPS_KEY, binding!!.role)
        assertEquals(1L, binding.versionCode)
        assertEquals("c".repeat(64), binding.apkSha256Hex)
        assertEquals(listOf("d".repeat(64)), binding.signerCertSha256)

        val pds = PdsInstallPathGate.resolveAuthorizedArtifact(claims, "com.iips.dotroid")
        assertEquals("approved_pds_version", pds!!.role)
        assertEquals(null, pds.versionCode)
    }

    @Test
    fun `App Pocket entries do not authorize unlisted packages`() {
        val claims = claimsWithAppPocket(emptyList())
        assertEquals(null, PdsInstallPathGate.resolveAuthorizedArtifact(claims, "com.iips.dotroid.lab.sacrificial"))
    }

    @Test
    fun `GateB1 LAB signer pin is accepted by trust-pin comparator`() {
        val gatePins = listOf(labGateB1SignerPin)
        val actual = listOf(
            // colon form as PackageSignatureValidator historically emitted
            "DA:F2:1D:20:EA:51:B1:DE:D2:48:2A:7A:D8:6A:61:1E:3C:49:79:5C:94:5D:0A:4A:72:06:3D:6F:43:12:D0:97",
        )
        val harness = PdsInstallPathGate(
            verifier = PdsManifestVerifier(),
            enrollmentCoordinator = testCoordinator(
                signer = object : PdsDeviceKeySigner {
                    override fun keyAlias() = "x"
                    override fun publicKeySpkiB64() = "x"
                    override fun publicKeyFingerprintSha256() = "x"
                    override fun signPayload(payloadBytes: ByteArray) = "x"
                    override fun attestationChainB64() = emptyList<String>()
                    override fun isStrongBoxBacked() = false
                    override fun isHardwareBacked() = false
                    override fun inspectHardwareBacking() =
                        PdsHardwareBackingClassifier.classify(
                            alias = "x",
                            apiLevel = 27,
                            isInsideSecureHardware = false,
                            securityLevelApi31 = PdsHardwareBackingClassifier.SECURITY_LEVEL_SOFTWARE,
                            aliasPresent = true,
                        )
                    override fun exportPrivateKeyBytes() =
                        throw UnsupportedOperationException("non-exportable")
                },
                store = PdsEnrollmentStateStore(
                    Files.createTempDirectory("pds-pin").resolve("s").toFile(),
                ),
                tempDir = Files.createTempDirectory("pds-pin-tmp").toFile(),
                transport = object : PdsEnrollmentCoordinator.PdsEnrollmentTransport {
                    override suspend fun requestChallenge(
                        enrollmentToken: String,
                        tenantId: String,
                        devicePublicKeySpkiB64: String?,
                        hardware: PdsEnrollmentCrypto.HardwareAttributes,
                    ) = throw UnsupportedOperationException("unused")

                    override suspend fun verifyEnrollment(
                        challengeId: String,
                        enrollmentToken: String,
                        tenantId: String,
                        devicePublicKeySpkiB64: String,
                        hardware: PdsEnrollmentCrypto.HardwareAttributes,
                        challengeSignatureB64Url: String,
                        attestation: PdsAttestationCollector.CollectedEvidence?,
                        recoveryNonce: String?,
                        recoverySignatureB64Url: String?,
                        claimedDeviceId: String?,
                    ) = throw UnsupportedOperationException("unused")
                },
            ),
        )
        assertEquals(null, harness.verifySignerPins(gatePins, actual))
        assertEquals(
            PdsInstallPathGate.FailureCode.SIGNER_MISMATCH,
            harness.verifySignerPins(
                gatePins,
                listOf("7a9ff20ebd2839a25f65ffa4bfefa7081eba1076617ed4dd78cac2b768f1d32d"),
            )!!.failureCode,
        )
    }
}
