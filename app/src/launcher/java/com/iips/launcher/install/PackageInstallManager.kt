package com.iips.launcher.install

import android.util.Log
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Orchestrates the APK installation pipeline: Manifest-bound Validation -> Silent Install.
 *
 * Manifest signature verification is mandatory. Callers that omit a signed
 * provisioning manifest are rejected before silent install is attempted.
 */
@Singleton
class PackageInstallManager @Inject constructor(
    private val verificationEngine: InstallVerificationEngine,
    private val silentInstallEngine: SilentInstallEngine,
    private val rollbackManager: InstallRollbackManager
) {
    companion object {
        private const val TAG = "PackageInstallManager"
    }

    data class InstallAttemptResult(
        val accepted: Boolean,
        val reason: String? = null,
    )

    /**
     * Entry point for installing an APK from a local file under a verified
     * SPEC-04 provisioning manifest.
     */
    fun installPackage(
        apkFile: File,
        packageName: String,
        manifestJws: String,
        expectedVendor: String? = null,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): InstallAttemptResult {
        Log.i(TAG, "Request to install package: $packageName (manifest-bound)")

        if (manifestJws.isBlank()) {
            Log.e(TAG, "Manifest JWS missing for $packageName. Aborting install.")
            rollbackManager.handleFailure(packageName, -1, "Manifest required")
            return InstallAttemptResult(false, "Manifest required")
        }

        val approval = verificationEngine.authorizeManifestBoundApk(
            apkFile = apkFile,
            expectedPackage = packageName,
            manifestJws = manifestJws,
            expectedVendor = expectedVendor,
            nowEpochSeconds = nowEpochSeconds,
        )
        if (approval == null) {
            Log.e(TAG, "Manifest-bound validation failed for $packageName. Aborting install.")
            rollbackManager.handleFailure(packageName, -1, "Manifest verification failed")
            return InstallAttemptResult(false, "Manifest verification failed")
        }

        return try {
            silentInstallEngine.installSilently(apkFile, packageName, approval)
            InstallAttemptResult(true)
        } catch (e: Exception) {
            Log.e(TAG, "Silent install initiation failed", e)
            rollbackManager.handleFailure(packageName, -1, e.message)
            InstallAttemptResult(false, e.message)
        }
    }

    /**
     * @deprecated Hash-only install path removed. Manifest JWS is mandatory.
     */
    @Deprecated(
        message = "Hash-only install path removed; provide signed manifestJws",
        level = DeprecationLevel.ERROR,
    )
    @Suppress("UNUSED_PARAMETER")
    fun installPackage(apkFile: File, packageName: String, expectedHash: String? = null) {
        Log.e(TAG, "Rejected legacy installPackage(hash) — manifest binding is mandatory")
        rollbackManager.handleFailure(packageName, -1, "Manifest required")
    }
}
