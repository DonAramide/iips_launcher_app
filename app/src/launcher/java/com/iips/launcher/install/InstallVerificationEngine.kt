package com.iips.launcher.install

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.iips.launcher.security.pds.PdsAttestationCollector
import com.iips.launcher.security.pds.PdsDeviceIdentityProbe
import com.iips.launcher.security.pds.PdsDeviceIdentityStatusClient
import com.iips.launcher.security.pds.PdsDeviceIdentityStatusKind
import com.iips.launcher.security.pds.PdsDeviceKeyProvisioner
import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCoordinator
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.security.pds.PdsInstallPathGate
import com.iips.launcher.security.pds.PdsManifestVerifier
import com.iips.launcher.security.pds.PdsPendingEnrollmentStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Validates APKs before installation. Manifest verification is mandatory —
 * there is no hash-only or unsigned fallback path.
 */
@Singleton
class InstallVerificationEngine @Inject constructor(
    @ApplicationContext private val context: Context
) {
    @Volatile
    private var gateOverride: PdsInstallPathGate? = null

    /** Test / integration seam — production uses the default on-device gate. */
    fun replaceGateForTests(gate: PdsInstallPathGate) {
        gateOverride = gate
    }

    fun clearGateOverrideForTests() {
        gateOverride = null
    }

    /**
     * Manifest-bound APK validation used by [PackageInstallManager] and
     * [com.iips.launcher.deployment.StagedInstallEngine].
     *
     * @return true only when the signed manifest is applied, the package is
     * authorized by that manifest, the on-disk APK SHA-256 matches, and the
     * APK signing certificate matches the manifest signer_cert_sha256 pins.
     */
    fun validateManifestBoundApk(
        apkFile: File,
        expectedPackage: String,
        manifestJws: String?,
        expectedVendor: String? = null,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Boolean = authorizeManifestBoundApk(
        apkFile, expectedPackage, manifestJws, expectedVendor, nowEpochSeconds,
    ) != null

    fun authorizeManifestBoundApk(
        apkFile: File,
        expectedPackage: String,
        manifestJws: String?,
        expectedVendor: String?,
        nowEpochSeconds: Long,
    ): PdsInstallPathGate.Approved? {
        Log.d(TAG, "Manifest-bound validation for $expectedPackage")
        val archiveInfo = readArchiveInfo(apkFile)
        val archivePackage = archiveInfo?.packageName
        val archiveSigners = readArchiveSignerCertSha256Hex(apkFile)
        val outcome = resolveGate().authorizeInstall(
            apkFile = apkFile,
            expectedPackage = expectedPackage,
            manifestJws = manifestJws,
            expectedVendor = expectedVendor,
            nowEpochSeconds = nowEpochSeconds,
            archivePackageName = archivePackage,
            actualSignerCertSha256Hex = archiveSigners,
            archiveVersionCode = archiveInfo?.let {
                @Suppress("DEPRECATION")
                if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
            },
        )
        if (!outcome.approved) {
            Log.e(
                TAG,
                "Install rejected code=${outcome.failureCode} reason=${outcome.failureReason}",
            )
            return null
        }
        Log.i(
            TAG,
            "Install authorized package=$expectedPackage role=${outcome.approvedResult?.binding?.role} " +
                "manifest=${outcome.approvedResult?.claims?.manifestId}",
        )
        return outcome.approvedResult
    }

    /**
     * @deprecated Removed optional-hash bypass. Always returns false.
     * Call [validateManifestBoundApk] instead.
     */
    @Deprecated(
        message = "Unsigned / hash-only APK validation is forbidden; use validateManifestBoundApk",
        replaceWith = ReplaceWith(
            "validateManifestBoundApk(apkFile, expectedPackage, manifestJws = \"\")"
        ),
        level = DeprecationLevel.ERROR,
    )
    @Suppress("UNUSED_PARAMETER")
    fun validateApk(apkFile: File, expectedPackage: String, expectedHash: String?): Boolean {
        Log.e(TAG, "Rejected legacy validateApk call — manifest binding is mandatory")
        return false
    }

    private fun resolveGate(): PdsInstallPathGate {
        gateOverride?.let { return it }
        return buildDefaultGate(context)
    }

    private fun readArchiveInfo(apkFile: File): android.content.pm.PackageInfo? {
        return try {
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse APK archive info", e)
            null
        }
    }

    /**
     * Extract APK signing-certificate SHA-256 digests (lowercase hex, no colons)
     * for comparison against SPEC-04 `signer_cert_sha256` pins.
     */
    fun readArchiveSignerCertSha256Hex(apkFile: File): List<String> {
        return try {
            val digests = LinkedHashSet<String>()
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                val modern = context.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.GET_SIGNING_CERTIFICATES,
                )
                val signers = modern?.signingInfo?.apkContentsSigners
                if (signers != null) {
                    for (sig in signers) {
                        digests.add(sha256Hex(sig.toByteArray()))
                    }
                }
            }
            if (digests.isEmpty()) {
                @Suppress("DEPRECATION")
                val legacy = context.packageManager.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.GET_SIGNATURES,
                )
                @Suppress("DEPRECATION")
                val signatures = legacy?.signatures
                if (signatures != null) {
                    for (sig in signatures) {
                        digests.add(sha256Hex(sig.toByteArray()))
                    }
                }
            }
            digests.toList()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read APK signing certificates", e)
            emptyList()
        }
    }

    companion object {
        private const val TAG = "InstallVerification"
        const val ENROLLMENT_STATE_FILE = "pds_enrollment.state"
        const val ENROLLMENT_PENDING_DIR = "pds_enrollment.pending"

        fun sha256Hex(data: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(data)
            return digest.joinToString("") { "%02x".format(it) }.lowercase(Locale.ROOT)
        }

        fun buildDefaultGate(context: Context): PdsInstallPathGate {
            val stateStore = PdsEnrollmentStateStore(File(context.filesDir, ENROLLMENT_STATE_FILE))
            val verifier = if (com.iips.launcher.BuildConfig.HOSTED_STAGING) {
                com.iips.launcher.security.pds.HostedTrust.manifestVerifier(context)
            } else {
                PdsManifestVerifier()
            }
            val coordinator = PdsEnrollmentCoordinator(
                signer = InstallPathUnusedSigner,
                provisioner = InstallPathUnusedProvisioner,
                stateStore = stateStore,
                transport = InstallPathUnusedTransport,
                identityStatus = InstallPathUnusedIdentityClient,
                pendingStore = PdsPendingEnrollmentStore(
                    File(context.filesDir, ENROLLMENT_PENDING_DIR)
                ),
            )
            return PdsInstallPathGate(verifier, coordinator)
        }
    }
}

/**
 * Install-path gate only calls [PdsEnrollmentCoordinator.applyVerifiedManifest],
 * which never touches signer/transport/provisioner. These stubs keep construction
 * fail-closed if misused.
 */
private object InstallPathUnusedSigner : PdsDeviceKeySigner {
    private fun blocked(): Nothing =
        throw UnsupportedOperationException("Install-path gate must not use device key signer")

    override fun keyAlias(): String = blocked()
    override fun publicKeySpkiB64(): String = blocked()
    override fun publicKeyFingerprintSha256(): String = blocked()
    override fun signPayload(payloadBytes: ByteArray): String = blocked()
    override fun attestationChainB64(): List<String> = blocked()
    override fun isStrongBoxBacked(): Boolean = blocked()
    override fun isHardwareBacked(): Boolean = blocked()
    override fun inspectHardwareBacking() = blocked()
    override fun exportPrivateKeyBytes(): ByteArray = blocked()
}

private object InstallPathUnusedProvisioner : PdsDeviceKeyProvisioner {
    override fun generateBoundToAttestationChallenge(attestationChallengeBytes: ByteArray) {
        throw UnsupportedOperationException("Install-path gate must not provision keys")
    }

    override fun keyExists(): Boolean = false
}

private object InstallPathUnusedTransport : PdsEnrollmentCoordinator.PdsEnrollmentTransport {
    override suspend fun requestChallenge(
        enrollmentToken: String,
        tenantId: String,
        devicePublicKeySpkiB64: String?,
        hardware: PdsEnrollmentCrypto.HardwareAttributes,
    ): PdsEnrollmentCoordinator.ChallengeResponse {
        throw UnsupportedOperationException("Install-path gate must not request enrollment challenges")
    }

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
    ): PdsEnrollmentCoordinator.EnrollmentResult {
        throw UnsupportedOperationException("Install-path gate must not verify enrollment")
    }
}

private object InstallPathUnusedIdentityClient : PdsDeviceIdentityStatusClient {
    override suspend fun probeRegisteredIdentity(
        deviceId: String,
        tenantId: String,
        enrollmentToken: String,
    ): PdsDeviceIdentityProbe {
        return PdsDeviceIdentityProbe(PdsDeviceIdentityStatusKind.CONFIRMED_PRESENT)
    }
}
