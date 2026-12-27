package com.iips.launcher.workers

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.iips.launcher.network.ConfigService
import com.iips.launcher.network.models.MdmEventRequest
import com.iips.launcher.storage.SecurePreferences
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import com.iips.launcher.install.InstallVerificationEngine
import com.iips.launcher.security.pds.PdsDeviceKeyManager
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.security.pds.PdsInstallPathGate
import java.io.File
import java.time.Instant
import java.util.UUID
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@HiltWorker
class InstallReportingWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val configService: ConfigService
) : CoroutineWorker(context, workerParams) {

    companion object {
        private const val TAG = "InstallReportingWorker"
        const val KEY_APP_ID = "app_id"
        const val KEY_VERSION = "version"
        const val KEY_STATUS = "status"
        const val KEY_ERROR_MESSAGE = "error_message"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (inputData.getString("manifest_id") != null) return@withContext reportManifestInstall()
        val context = applicationContext
        
        if (!SecurePreferences.isRegistered(context)) {
            Log.w(TAG, "Device not registered, cannot report install result")
            return@withContext Result.failure()
        }

        val token = SecurePreferences.getDeviceToken(context) ?: return@withContext Result.failure()

        val appId = inputData.getString(KEY_APP_ID) ?: return@withContext Result.failure()
        val version = inputData.getString(KEY_VERSION) ?: "unknown"
        val status = inputData.getString(KEY_STATUS) ?: "FAILED"
        val errorMessage = inputData.getString(KEY_ERROR_MESSAGE)

        val eventType = if (status == "SUCCESS") "INSTALL_SUCCESS" else "INSTALL_FAILURE"
        val payload = mapOf(
            "package_name" to appId,
            "version" to version,
            "error" to (errorMessage ?: "")
        )

        val request = MdmEventRequest(
            type = eventType,
            payload = payload
        )

        try {
            Log.d(TAG, "Reporting install event for \$appId: \$eventType")
            val response = configService.sendEvent("Bearer \$token", request)

            if (response.isSuccessful) {
                Log.d(TAG, "Successfully reported install event.")
                Result.success()
            } else {
                Log.e(TAG, "Failed to report install event: \${response.code()}")
                if (response.code() in 500..599 || response.code() == 429) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reporting install event", e)
            Result.retry()
        }
    }

    private suspend fun reportManifestInstall(): Result {
        val context = applicationContext
        val manifestId = inputData.getString("manifest_id") ?: return Result.failure()
        val manifestVersion = inputData.getLong("manifest_version", 0L)
        val packageName = inputData.getString("package_name") ?: return Result.failure()
        val expectedHash = inputData.getString("apk_sha256") ?: return Result.failure()
        val expectedSigners = inputData.getStringArray("signer_sha256") ?: return Result.failure()
        val state = PdsEnrollmentStateStore(
            File(context.filesDir, InstallVerificationEngine.ENROLLMENT_STATE_FILE),
        ).current() ?: return Result.failure()
        if (!state.pdsEnrollmentComplete || !state.mdmRegistrationComplete || manifestVersion < 1 ||
            state.deviceId != inputData.getString("device_id") ||
            state.tenantId != inputData.getString("tenant_id")
        ) return Result.failure()

        return try {
            @Suppress("DEPRECATION")
            val installed = context.packageManager.getPackageInfo(packageName, 0)
            val apk = File(requireNotNull(installed.applicationInfo).sourceDir)
            val actualSigner = InstallVerificationEngine(context).readArchiveSignerCertSha256Hex(apk).singleOrNull()
            if (actualSigner == null || actualSigner !in expectedSigners ||
                PdsInstallPathGate.hashFileSha256Hex(apk) != expectedHash
            ) return Result.failure()
            @Suppress("DEPRECATION")
            val versionCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
                installed.longVersionCode
            } else {
                installed.versionCode.toLong()
            }
            val body = JSONObject()
                .put("device_id", state.deviceId)
                .put("tenant_id", state.tenantId)
                .put("manifest_id", manifestId)
                .put("manifest_version", manifestVersion)
                .put("packages", JSONArray().put(JSONObject()
                    .put("package_name", packageName)
                    .put("installed_version_code", versionCode)
                    .put("installed_signer_sha256", actualSigner)
                    .put("state", "installed")))
                .toString().toByteArray(Charsets.UTF_8)
            val timestamp = Instant.now().epochSecond
            val nonce = UUID.randomUUID().toString()
            val signingBytes = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
                PdsEnrollmentCrypto.DeviceRequestSigningParams(
                    method = "POST",
                    path = "/api/v1/device/pds/manifest/status",
                    deviceId = state.deviceId,
                    keyId = state.deviceKeyId,
                    timestampSec = timestamp,
                    nonce = nonce,
                    bodyBytes = body,
                ),
            )
            val signature = PdsDeviceKeyManager().signPayload(signingBytes)
            val response = configService.reportPdsManifestStatus(
                "kid=${state.deviceKeyId},ts=$timestamp,nonce=$nonce,sig=$signature",
                body.toRequestBody("application/json".toMediaType()),
            )
            response.body()?.close()
            response.errorBody()?.close()
            when {
                response.isSuccessful -> Result.success()
                response.code() >= 500 || response.code() == 429 -> Result.retry()
                else -> Result.failure()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: java.io.IOException) {
            Result.retry()
        } catch (_: Exception) {
            Result.failure()
        }
    }
}
