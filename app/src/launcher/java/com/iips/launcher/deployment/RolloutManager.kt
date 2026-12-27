package com.iips.launcher.deployment

import android.util.Log
import com.iips.launcher.deployment.data.DeploymentDao
import com.iips.launcher.deployment.data.DeploymentRecord
import com.google.gson.Gson
import java.io.File
import java.net.URI
import javax.net.ssl.HttpsURLConnection
import com.iips.launcher.security.pds.PdsCanonicalCommandEnvelope
import com.iips.launcher.security.pds.PdsDeviceKeyManager
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.install.InstallVerificationEngine
import java.time.Instant
import java.util.UUID
import com.iips.launcher.deployment.verification.DeploymentVerifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import android.content.Context

/**
 * Orchestrates the execution of enterprise rollouts on the device.
 */
@Singleton
class RolloutManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deploymentDao: DeploymentDao,
    private val convergenceTracker: DeploymentConvergenceTracker,
    private val cohortService: com.iips.launcher.deployment.rollout.RolloutCohortService,
    private val segmentationEngine: com.iips.launcher.deployment.rollout.RolloutSegmentationEngine,
    private val stagedInstallEngine: StagedInstallEngine,
    private val deploymentVerifier: DeploymentVerifier,
    private val rollbackCoordinator: RollbackCoordinator
) {
    @Volatile
    private var isRolloutFrozen: Boolean = false

    fun setRolloutFrozen(frozen: Boolean) {
        this.isRolloutFrozen = frozen
        Log.w(TAG, "Rollout execution state changed: Frozen=\$frozen")
    }
    companion object {
        private const val TAG = "RolloutManager"
    }

    private val scope = CoroutineScope(Dispatchers.IO)

    /**
     * Initiates a rollout from an MDM command.
     */
    fun handleRolloutCommand(command: PdsCanonicalCommandEnvelope.CanonicalCommandClaims) {
        val deploymentId = command.commandId
        
        scope.launch {
            // 1. Safety Check: Is there already an active deployment?
            val existing = deploymentDao.getAllDeployments()
                .find { it.state != DeploymentConvergenceTracker.DeploymentState.CONVERGED.name && 
                         it.state != DeploymentConvergenceTracker.DeploymentState.FAILED.name &&
                         it.state != DeploymentConvergenceTracker.DeploymentState.ROLLED_BACK.name }
            
            if (existing != null) {
                Log.e(TAG, "Cannot start rollout \$deploymentId: Deployment \${existing.deploymentId} is already in progress (\${existing.state})")
                convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.FAILED, "Concurrent deployment conflict")
                return@launch
            }

            // 2. Blast Radius Containment: Check for recent rollbacks
            val recentRollbacks = deploymentDao.getAllDeployments()
                .filter { it.state == DeploymentConvergenceTracker.DeploymentState.ROLLED_BACK.name && 
                          System.currentTimeMillis() - it.startTime < 3600000 } // last hour
            
            if (recentRollbacks.size >= 2) {
                Log.e(TAG, "Rollout \$deploymentId blocked: Too many recent rollbacks detected")
                convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.FAILED, "Deployment safety threshold exceeded")
                return@launch
            }

            // 3. Safety Gate: Rollout Freeze
            if (isRolloutFrozen) {
                Log.w(TAG, "Deployment \$deploymentId blocked: Rollout system is FROZEN")
                convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.FAILED, "Rollout system frozen")
                return@launch
            }

            val payload = runCatching { Gson().fromJson(Gson().toJsonTree(command.payload), RolloutPayload::class.java) }.getOrNull()
            val apkUrl = payload?.apk_url.orEmpty()
            val version = payload?.version.orEmpty()
            val manifestJws = payload?.manifest_jws.orEmpty()
            val packageName = payload?.package_name.orEmpty()
            val targetCohorts = payload?.target_cohorts.orEmpty()
            val targetPercentage = payload?.target_percentage ?: 100
            if (manifestJws.isBlank() || apkUrl.isBlank() || version.isBlank() ||
                packageName !in setOf(context.packageName, "com.dotroid.ee", "com.dotroid.ee.adapter.topwise") ||
                targetPercentage !in 1..100
            ) {
                convergenceTracker.recordFailure(deploymentId, "Incomplete manifest-bound rollout payload")
                return@launch
            }

            // 4. Cohort & Segmentation Targeting
            if (targetCohorts.isNotEmpty() && !cohortService.matchesTarget(targetCohorts)) {
                Log.w(TAG, "Device not in target cohorts \$targetCohorts. Skipping.")
                convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.FAILED, "Cohort mismatch")
                return@launch
            }

            if (!segmentationEngine.isEligible(targetPercentage, deploymentId)) {
                Log.i(TAG, "Device not in target percentage bucket (\$targetPercentage%). Skipping.")
                convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.FAILED, "Percentage bucket exclusion")
                return@launch
            }

            // 5. Record the deployment
            val record = DeploymentRecord(
                deploymentId = deploymentId,
                version = version,
                apkUrl = apkUrl,
                cohortId = targetCohorts.joinToString(","),
                state = DeploymentConvergenceTracker.DeploymentState.PENDING.name,
                startTime = System.currentTimeMillis()
            )
            deploymentDao.insertDeployment(record)

            // 6. Start execution (manifest-bound; blank JWS is rejected by the gate)
            executeRollout(deploymentId, apkUrl, version, packageName, manifestJws)
        }
    }

    private data class RolloutPayload(
        val apk_url: String?,
        val version: String?,
        val package_name: String?,
        val manifest_jws: String?,
        val target_cohorts: List<String>?,
        val target_percentage: Int?,
    )

    private suspend fun executeRollout(
        deploymentId: String,
        apkUrl: String,
        version: String,
        packageName: String,
        manifestJws: String,
    ) {
        convergenceTracker.updateState(deploymentId, DeploymentConvergenceTracker.DeploymentState.DOWNLOADING)
        val tempApk = File.createTempFile("deployment_", ".apk", context.cacheDir)
        try {
            val uri = URI(apkUrl)
            require(uri.scheme == "https" && uri.host != null && uri.rawUserInfo == null)
            val connection = uri.toURL().openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                authenticateAssignedDownload(uri, connection)
                check(connection.responseCode == 200) { "APK download failed" }
                connection.inputStream.use { input ->
                    tempApk.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= 200L * 1024 * 1024) { "APK download exceeds size limit" }
                            output.write(buffer, 0, count)
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
            Log.i(TAG, "Executing staged install for $packageName $version")
            stagedInstallEngine.executeStagedInstall(
                deploymentId = deploymentId,
                apkFile = tempApk,
                packageName = packageName,
                manifestJws = manifestJws,
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            convergenceTracker.recordFailure(deploymentId, "Rollout download or install failed")
            Log.w(TAG, "Rollout $deploymentId failed: ${failure.javaClass.simpleName}")
        } finally {
            tempApk.delete()
        }
    }

    private fun authenticateAssignedDownload(uri: URI, connection: HttpsURLConnection) {
        if (!com.iips.launcher.BuildConfig.HOSTED_STAGING ||
            uri.host != "staging-quasar.iips.app" || uri.port !in listOf(-1, 443) ||
            uri.rawQuery != null || !Regex("/api/v1/device/pds/mp45p/artifacts/[a-f0-9]{64}").matches(uri.rawPath)
        ) return
        val state = requireNotNull(PdsEnrollmentStateStore(
            File(context.filesDir, InstallVerificationEngine.ENROLLMENT_STATE_FILE),
        ).current())
        require(state.pdsEnrollmentComplete && state.mdmRegistrationComplete)
        val timestamp = Instant.now().epochSecond
        val nonce = UUID.randomUUID().toString()
        val signingBytes = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = "GET",
                path = uri.rawPath,
                deviceId = state.deviceId,
                keyId = state.deviceKeyId,
                timestampSec = timestamp,
                nonce = nonce,
            ),
        )
        val signature = PdsDeviceKeyManager().signPayload(signingBytes)
        connection.setRequestProperty("X-Dotroid-Device-Id", state.deviceId)
        connection.setRequestProperty("X-Dotroid-Tenant-Id", state.tenantId)
        connection.setRequestProperty(
            "X-Dotroid-Signature",
            "kid=${state.deviceKeyId},ts=$timestamp,nonce=$nonce,sig=$signature",
        )
    }

    /**
     * Resumes validation after a restart if a deployment was in progress.
     */
    fun resumeDeploymentValidation() {
        scope.launch {
            val activeDeployments = deploymentDao.getAllDeployments()
                .filter { it.state == DeploymentConvergenceTracker.DeploymentState.INSTALLING.name || 
                          it.state == DeploymentConvergenceTracker.DeploymentState.VALIDATING.name }
            
            for (deployment in activeDeployments) {
                val success = deploymentVerifier.verifyDeployment(deployment.deploymentId)
                if (!success) {
                    rollbackCoordinator.executeRollback(deployment.deploymentId, "Post-install validation failed")
                }
            }
        }
    }
}
