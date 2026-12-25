package com.iips.launcher.deployment

import android.content.Context
import android.util.Log
import com.iips.launcher.install.InstallVerificationEngine
import com.iips.launcher.install.SilentInstallEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A transactional wrapper around the SilentInstallEngine for enterprise rollouts.
 * Manifest verification is mandatory — unsigned staged installs are rejected.
 */
@Singleton
class StagedInstallEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val silentInstallEngine: SilentInstallEngine,
    private val verificationEngine: InstallVerificationEngine,
    private val checkpointManager: DeploymentCheckpointManager,
    private val convergenceTracker: DeploymentConvergenceTracker
) {
    companion object {
        private const val TAG = "StagedInstall"
    }

    /**
     * Executes a staged installation with checkpoints and tracking under a
     * verified SPEC-04 provisioning manifest.
     */
    suspend fun executeStagedInstall(
        deploymentId: String,
        apkFile: File,
        packageName: String,
        manifestJws: String,
        expectedVendor: String? = null,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ) {
        Log.i(TAG, "Starting staged install for $deploymentId")

        try {
            convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.VERIFYING)
            if (manifestJws.isBlank()) {
                convergenceTracker.recordFailure(deploymentId, "Verification failed: signed manifest required")
                return
            }
            val approval = verificationEngine.authorizeManifestBoundApk(
                apkFile = apkFile,
                expectedPackage = packageName,
                manifestJws = manifestJws,
                expectedVendor = expectedVendor,
                nowEpochSeconds = nowEpochSeconds,
            )
            if (approval == null) {
                convergenceTracker.recordFailure(deploymentId, "Verification failed: manifest-bound APK validation failed")
                return
            }

            checkpointManager.createCheckpoint(deploymentId)

            convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.INSTALLING)
            silentInstallEngine.installSilently(apkFile, packageName, approval)
        } catch (e: Exception) {
            Log.e(TAG, "Staged install failed", e)
            convergenceTracker.recordFailure(deploymentId, e.message ?: "Unknown error")
        }
    }
}
