package com.iips.launcher.security.pds

import java.io.File
import java.util.Locale

/**
 * Stage 6 install-path enforcement: signed SPEC-04 manifest verification is
 * mandatory before any APK may be approved for silent / staged installation.
 *
 * Fail-closed — blank manifests, unverified signatures, wrong device/tenant
 * bindings, unauthorized packages, missing/invalid apk_sha256, signer pin
 * mismatches, and hash mismatches are all rejected. There is no optional/bypass path.
 *
 * APK signing-certificate SHA-256 digests from the archive must match the
 * manifest `signer_cert_sha256` allowlist for the authorized package (LAB GateB1
 * or other approved trust pins). Missing pins or unread archive signers fail closed.
 */
class PdsInstallPathGate(
    private val verifier: PdsManifestVerifier,
    private val enrollmentCoordinator: PdsEnrollmentCoordinator,
    private val fileSha256Hex: (File) -> String = Companion::hashFileSha256Hex,
) {
    enum class FailureCode {
        MANIFEST_REQUIRED,
        MANIFEST_REJECTED,
        ARTIFACT_UNAUTHORIZED,
        ARTIFACT_HASH_MISSING,
        ARTIFACT_HASH_INVALID,
        ARTIFACT_HASH_MISMATCH,
        SIGNER_PIN_MISSING,
        SIGNER_UNREADABLE,
        SIGNER_MISMATCH,
        APK_MISSING,
        PACKAGE_MISMATCH,
        ARCHIVE_UNREADABLE,
        VERSION_MISMATCH,
    }

    data class ArtifactBinding(
        val packageName: String,
        val apkSha256Hex: String,
        val role: String,
        val signerCertSha256: List<String>,
        /** Exact version required by the manifest entry; null when the role does not pin one. */
        val versionCode: Long? = null,
    )

    data class Approved(
        val claims: PdsManifestVerifier.CanonicalManifestClaims,
        val binding: ArtifactBinding,
        val actualApkSha256Hex: String,
    )

    data class Outcome(
        val approved: Boolean,
        val failureCode: FailureCode? = null,
        val failureReason: String? = null,
        val approvedResult: Approved? = null,
    )

    fun authorizeInstall(
        apkFile: File,
        expectedPackage: String,
        manifestJws: String?,
        expectedVendor: String? = null,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        archivePackageName: String? = null,
        /**
         * SHA-256 digests (lowercase hex, no colons) of signing certificates
         * extracted from the APK archive. Required when the manifest pin list
         * is non-empty; empty/null fails closed as [FailureCode.SIGNER_UNREADABLE].
         */
        actualSignerCertSha256Hex: List<String>? = null,
        archiveVersionCode: Long? = null,
    ): Outcome {
        if (manifestJws.isNullOrBlank()) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.MANIFEST_REQUIRED,
                failureReason = "Signed PDS provisioning manifest is mandatory for installation",
            )
        }
        if (!apkFile.exists() || !apkFile.isFile) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.APK_MISSING,
                failureReason = "APK file not found",
            )
        }
        if (expectedPackage.isBlank()) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.PACKAGE_MISMATCH,
                failureReason = "Expected package name is blank",
            )
        }

        val claims: PdsManifestVerifier.CanonicalManifestClaims
        try {
            claims = enrollmentCoordinator.applyVerifiedManifest(
                verifier = verifier,
                manifestJws = manifestJws,
                nowEpochSeconds = nowEpochSeconds,
                expectedVendor = expectedVendor,
            )
        } catch (e: SecurityException) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.MANIFEST_REJECTED,
                failureReason = e.message ?: "Manifest verification rejected",
            )
        } catch (e: Exception) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.MANIFEST_REJECTED,
                failureReason = e.message ?: "Manifest verification failed",
            )
        }

        val binding = resolveAuthorizedArtifact(claims, expectedPackage.trim())
            ?: return Outcome(
                approved = false,
                failureCode = FailureCode.ARTIFACT_UNAUTHORIZED,
                failureReason = "Package $expectedPackage is not authorized by the verified manifest",
            )

        if (binding.apkSha256Hex.isBlank()) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.ARTIFACT_HASH_MISSING,
                failureReason = "Manifest authorized package is missing apk_sha256",
            )
        }
        if (!SHA256_HEX.matches(binding.apkSha256Hex)) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.ARTIFACT_HASH_INVALID,
                failureReason = "Manifest apk_sha256 is not a 64-char hex digest",
            )
        }

        if (archivePackageName != null && archivePackageName != expectedPackage.trim()) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.PACKAGE_MISMATCH,
                failureReason = "APK archive package $archivePackageName does not match expected $expectedPackage",
            )
        }

        if (binding.versionCode != null && archiveVersionCode != binding.versionCode) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.VERSION_MISMATCH,
                failureReason = "APK version $archiveVersionCode does not match manifest version ${binding.versionCode}",
            )
        }

        val actualHash = fileSha256Hex(apkFile)
        if (!actualHash.equals(binding.apkSha256Hex, ignoreCase = true)) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.ARTIFACT_HASH_MISMATCH,
                failureReason = "APK SHA-256 mismatch for $expectedPackage",
            )
        }

        val signerCheck = verifySignerPins(
            approvedPins = binding.signerCertSha256,
            actualCertSha256Hex = actualSignerCertSha256Hex,
        )
        if (signerCheck != null) {
            return signerCheck
        }

        return Outcome(
            approved = true,
            approvedResult = Approved(
                claims = claims,
                binding = binding,
                actualApkSha256Hex = actualHash.lowercase(Locale.ROOT),
            ),
        )
    }

    /**
     * Fail-closed signer policy: manifest must pin at least one cert SHA-256,
     * archive certs must be readable, and at least one actual cert must match a pin.
     */
    fun verifySignerPins(
        approvedPins: List<String>,
        actualCertSha256Hex: List<String>?,
    ): Outcome? {
        val pins = approvedPins.map { normalizeCertSha256(it) }.filter { it.isNotEmpty() }
        if (pins.isEmpty()) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.SIGNER_PIN_MISSING,
                failureReason = "Manifest authorized package is missing signer_cert_sha256 trust pins",
            )
        }
        if (!pins.all { SHA256_HEX.matches(it) }) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.SIGNER_PIN_MISSING,
                failureReason = "Manifest signer_cert_sha256 contains an invalid digest",
            )
        }
        val actual = actualCertSha256Hex
            ?.map { normalizeCertSha256(it) }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        if (actual.isEmpty()) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.SIGNER_UNREADABLE,
                failureReason = "APK signing certificate fingerprints could not be read",
            )
        }
        val matched = actual.any { cert -> pins.any { pin -> pin.equals(cert, ignoreCase = true) } }
        if (!matched) {
            return Outcome(
                approved = false,
                failureCode = FailureCode.SIGNER_MISMATCH,
                failureReason = "APK signing certificate does not match manifest signer_cert_sha256 pins",
            )
        }
        return null
    }

    companion object {
        private val SHA256_HEX = Regex("^[0-9a-fA-F]{64}$")

        /** Normalize colon-separated or bare hex cert digests to lowercase hex. */
        fun normalizeCertSha256(raw: String): String {
            return raw.trim().replace(":", "").lowercase(Locale.ROOT)
        }

        fun resolveAuthorizedArtifact(
            claims: PdsManifestVerifier.CanonicalManifestClaims,
            packageName: String,
        ): ArtifactBinding? {
            val candidates = listOfNotNull(
                claims.approvedPdsVersion?.let { it to "approved_pds_version" },
                claims.approvedEeVersion?.let { it to "approved_ee_version" },
                claims.approvedVendorAdapter?.let { it to "approved_vendor_adapter" },
            ) + claims.approvedAppPocketApps.map { it to PdsManifestVerifier.APP_POCKET_APPS_KEY }
            val matches = candidates.mapNotNull { (map, role) ->
                val pkg = (map["package_name"] as? String)?.trim()
                if (pkg != packageName) {
                    null
                } else {
                    val sha = (map["apk_sha256"] as? String)?.trim().orEmpty()
                    val signers = when (val raw = map["signer_cert_sha256"]) {
                        is List<*> -> raw.mapNotNull { (it as? String)?.trim()?.takeIf { s -> s.isNotEmpty() } }
                        is String -> listOf(raw.trim()).filter { it.isNotEmpty() }
                        else -> emptyList()
                    }
                    ArtifactBinding(
                        packageName = pkg,
                        apkSha256Hex = sha.lowercase(Locale.ROOT),
                        role = role,
                        signerCertSha256 = signers.map { it.lowercase(Locale.ROOT) },
                        versionCode = if (role == PdsManifestVerifier.APP_POCKET_APPS_KEY) {
                            map["version_code"] as? Long
                        } else {
                            null
                        },
                    )
                }
            }
            return matches.singleOrNull() ?: matches.firstOrNull()
        }

        fun hashFileSha256Hex(file: File): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (read > 0) digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
