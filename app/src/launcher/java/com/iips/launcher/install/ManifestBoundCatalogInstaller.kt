package com.iips.launcher.install

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.gson.JsonParser
import com.iips.launcher.network.ConfigService
import com.iips.launcher.network.models.AppCatalogResponse
import com.iips.launcher.security.pds.PdsDeviceKeyManager
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.storage.SecurePreferences
import kotlinx.coroutines.CancellationException
import java.io.File
import java.time.Instant
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Downloads Quasar App Pocket catalog APKs and installs them only under a
 * signed PDS provisioning manifest.
 *
 * [autoInstallPending] is the unattended path used after catalog sync: an app
 * is attempted only when the freshly fetched signed manifest lists it under
 * `approved_app_pocket_apps` with the exact catalog version. That payload
 * check is an unauthenticated pre-filter (it avoids downloading unauthorized
 * APKs); the real authorization — JWS signature, device/tenant binding,
 * archive package/version, SHA-256 and signer pins — still happens inside
 * [PackageInstallManager.installPackage] before any install session commits.
 * Apps the manifest does not authorize (for example the held EE / vendor
 * adapter paths) are never auto-installed.
 */
@Singleton
class ManifestBoundCatalogInstaller @Inject constructor(
    private val configService: ConfigService,
    private val packageInstallManager: PackageInstallManager,
) {
    companion object {
        private const val TAG = "AppPocketAutoInstall"
        private const val PREFS_NAME = "app_pocket_auto_install"
        private const val THROTTLE_MS = 10 * 60 * 1000L
        private val APP_ID_URL = Regex("device/apps/([a-fA-F0-9-]{36})/download")

        /**
         * Fail-closed pre-filter: true only when the manifest payload lists
         * [packageName] under `approved_app_pocket_apps` with exactly
         * [versionCode]. Any malformed, blank or partial manifest is false.
         */
        fun manifestAuthorizesAppPocketApp(
            manifestJws: String?,
            packageName: String,
            versionCode: Long,
        ): Boolean {
            return try {
                val parts = manifestJws?.split('.') ?: return false
                if (parts.size != 3) return false
                val payload = parts[1]
                val padded = payload + "=".repeat((4 - payload.length % 4) % 4)
                val json = String(Base64.getUrlDecoder().decode(padded), Charsets.UTF_8)
                val root = JsonParser.parseString(json).asJsonObject
                val apps = root.getAsJsonArray("approved_app_pocket_apps") ?: return false
                apps.any { entry ->
                    val obj = runCatching { entry.asJsonObject }.getOrNull() ?: return@any false
                    val pkg = runCatching { obj.get("package_name")?.asString }.getOrNull()
                    val ver = runCatching { obj.get("version_code")?.asLong }.getOrNull()
                    pkg == packageName && ver == versionCode
                }
            } catch (e: Exception) {
                false
            }
        }
    }

    /** Fetches the device's freshly signed provisioning manifest (device-key signed request). */
    suspend fun fetchInstallManifest(context: Context): String {
        val state = requireNotNull(
            PdsEnrollmentStateStore(
                File(context.filesDir, InstallVerificationEngine.ENROLLMENT_STATE_FILE),
            ).current()
        )
        require(state.pdsEnrollmentComplete && state.mdmRegistrationComplete)
        val timestamp = Instant.now().epochSecond
        val nonce = UUID.randomUUID().toString()
        val signingBytes = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
            PdsEnrollmentCrypto.DeviceRequestSigningParams(
                method = "GET",
                path = "/api/v1/device/pds/manifest",
                canonicalQuery = "device_id=${state.deviceId}&tenant_id=${state.tenantId}",
                deviceId = state.deviceId,
                keyId = state.deviceKeyId,
                timestampSec = timestamp,
                nonce = nonce,
            ),
        )
        val signature = PdsDeviceKeyManager().signPayload(signingBytes)
        val response = configService.fetchPdsManifest(
            state.deviceId, state.tenantId,
            "kid=${state.deviceKeyId},ts=$timestamp,nonce=$nonce,sig=$signature",
        )
        check(response.isSuccessful) { "Manifest fetch rejected (HTTP ${response.code()})" }
        val body = requireNotNull(response.body())
        return requireNotNull((body.getAsJsonObject("data") ?: body).get("manifest_jws")?.asString)
    }

    /** Downloads the catalog-assigned APK matching [packageName] + [versionCode] to [output]. */
    suspend fun downloadAssignedApk(
        context: Context,
        packageName: String,
        versionCode: Long,
        output: File,
    ) {
        val token = requireNotNull(SecurePreferences.getDeviceToken(context))
        val response = configService.fetchAppCatalog("Bearer $token")
        check(response.isSuccessful)
        val assignedApp = requireNotNull(response.body()?.singleOrNull {
            it.packageName == packageName && it.versionCode == versionCode
        })
        downloadCatalogApk(token, assignedApp, output)
    }

    /** Downloads one catalog entry's APK bytes (unchanged) to [output], capped at 250 MB. */
    suspend fun downloadCatalogApk(token: String, catalogApp: AppCatalogResponse, output: File) {
        val match = requireNotNull(APP_ID_URL.matchEntire(catalogApp.apkUrl)) {
            "Unexpected catalog APK URL for ${catalogApp.packageName}"
        }
        val download = configService.downloadAppPocketApk(match.groupValues[1], "Bearer $token")
        check(download.isSuccessful)
        val body = requireNotNull(download.body())
        body.use {
            body.byteStream().use { input ->
                output.outputStream().use { target ->
                    val buffer = ByteArray(64 * 1024)
                    var remaining = 250L * 1024 * 1024
                    while (true) {
                        val size = input.read(buffer)
                        if (size < 0) break
                        remaining -= size
                        check(remaining >= 0) { "APK exceeds download size limit" }
                        target.write(buffer, 0, size)
                    }
                }
            }
        }
    }

    /**
     * Auto-installs every pending catalog app the signed manifest authorizes.
     *
     * @param pendingApps catalog entry to resolved (installed) package name.
     * @return package names whose install session was accepted by
     * [PackageInstallManager] (Android may still require its system
     * confirmation on non-device-owner terminals).
     */
    suspend fun autoInstallPending(
        context: Context,
        pendingApps: List<Pair<AppCatalogResponse, String>>,
        onProgress: (suspend (packageName: String, downloadStatus: String, progress: Int) -> Unit)? = null,
    ): List<String> {
        if (pendingApps.isEmpty()) return emptyList()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            Log.w(TAG, "Auto-install skipped: install-from-unknown-apps not allowed for Dotroid")
            return emptyList()
        }

        val manifestJws = try {
            fetchInstallManifest(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Auto-install skipped: manifest fetch failed (${e.javaClass.simpleName})")
            return emptyList()
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val accepted = mutableListOf<String>()
        for ((catalogApp, packageName) in pendingApps) {
            if (!manifestAuthorizesAppPocketApp(manifestJws, packageName, catalogApp.versionCode)) {
                Log.i(TAG, "Auto-install skipped (not manifest-authorized): $packageName")
                continue
            }
            val throttleKey = "$packageName@${catalogApp.versionCode}"
            val now = System.currentTimeMillis()
            val lastAttempt = prefs.getLong(throttleKey, 0L)
            if (lastAttempt > 0L && now - lastAttempt < THROTTLE_MS) {
                Log.i(TAG, "Auto-install throttled for $throttleKey")
                continue
            }
            prefs.edit().putLong(throttleKey, now).apply()

            var temporaryApk: File? = null
            try {
                onProgress?.invoke(packageName, "DOWNLOADING", 15)
                val token = requireNotNull(SecurePreferences.getDeviceToken(context))
                val file = File.createTempFile("app-pocket-auto-", ".apk", context.cacheDir)
                    .also { temporaryApk = it }
                downloadCatalogApk(token, catalogApp, file)
                onProgress?.invoke(packageName, "COMPLETED", 100)
                val result = packageInstallManager.installPackage(file, packageName, manifestJws)
                if (result.accepted) {
                    accepted += packageName
                    Log.i(TAG, "Auto-install requested: $throttleKey")
                } else {
                    onProgress?.invoke(packageName, "FAILED", 0)
                    Log.w(TAG, "Auto-install rejected: $packageName (${result.reason})")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onProgress?.invoke(packageName, "FAILED", 0)
                Log.w(TAG, "Auto-install failed: $packageName (${e.javaClass.simpleName})")
            } finally {
                temporaryApk?.delete()
            }
        }
        return accepted
    }
}
