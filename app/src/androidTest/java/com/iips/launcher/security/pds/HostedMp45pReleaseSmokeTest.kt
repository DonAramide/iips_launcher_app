package com.iips.launcher.security.pds

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import com.iips.launcher.BuildConfig
import com.iips.launcher.security.SecurityUtils
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HostedMp45pReleaseSmokeTest {
    @Test
    fun verifyExistingEnrollmentAndDownloadAssignedApks() {
        check(BuildConfig.HOSTED_STAGING)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val expectedSerial = requireNotNull(args.getString("serial"))
        val expectedPds = requireNotNull(args.getString("pds_sha256"))
        val expectedEe = requireNotNull(args.getString("ee_sha256"))
        val serial = requireNotNull(SecurityUtils.getHardwareSerialNumber(context))
        check(serial == expectedSerial)
        val state = requireNotNull(PdsEnrollmentStateStore(File(context.filesDir, "pds_enrollment.state")).current())
        check(state.pdsEnrollmentComplete && state.mdmRegistrationComplete)
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).also {
            HostedTrust.configure(context, it)
        }.build()
        val signer = PdsDeviceKeyManager()
        val root = BuildConfig.BASE_URL.removeSuffix("/api/v1/")
        val query = "device_id=${state.deviceId}&tenant_id=${state.tenantId}"
        fun get(path: String, canonicalQuery: String = ""): okhttp3.Response {
            val ts = Instant.now().epochSecond
            val nonce = UUID.randomUUID().toString()
            val key = state.deviceKeyId
            val bytes = PdsEnrollmentCrypto.buildDeviceRequestSigningBytes(
                PdsEnrollmentCrypto.DeviceRequestSigningParams(
                    method = "GET", path = path, canonicalQuery = canonicalQuery,
                    deviceId = state.deviceId, keyId = key, timestampSec = ts, nonce = nonce
                )
            )
            val suffix = canonicalQuery.takeIf { it.isNotEmpty() }?.let { "?$it" }.orEmpty()
            val request = Request.Builder().url(root + path + suffix)
                .header("X-Dotroid-Device-Id", state.deviceId)
                .header("X-Dotroid-Tenant-Id", state.tenantId)
                .header("X-Dotroid-Signature", "kid=$key,ts=$ts,nonce=$nonce,sig=${signer.signPayload(bytes)}")
                .build()
            return client.newCall(request).execute()
        }

        args.getString("rexconnect_tid")?.let { tid ->
            require(tid.matches(Regex("[A-Za-z0-9]{8}")))
            val mid = requireNotNull(args.getString("rexconnect_mid"))
            get("/api/v1/device/pds/rexconnect-assignment", "$query&terminal_id=$tid").use { response ->
                check(response.isSuccessful) { "RexConnect preflight HTTP ${response.code}" }
                val data = JsonParser().parse(requireNotNull(response.body).string())
                    .asJsonObject.getAsJsonObject("data")
                check(data["processor"].asString == "Global Accelerex")
                check(data["terminal_id"].asString == tid)
                check(data["configured_merchant_id"].asString == mid)
                check(data.getAsJsonObject("key_exchange")["status"].asString == "active") {
                    "RexConnect key exchange is not active"
                }
            }
        }

        val manifest = get("/api/v1/device/pds/manifest", query).use { response ->
            check(response.isSuccessful) { "Manifest HTTP ${response.code}" }
            JsonParser().parse(response.body!!.string())
                .asJsonObject.getAsJsonObject("data")["manifest_jws"].asString
        }
        val verified = HostedTrust.manifestVerifier(context).verifyManifestJws(
            manifest, PdsManifestVerifier.VerificationOptions(
                expectedDeviceId = state.deviceId, expectedDeviceIdentityRef = state.deviceIdentityRef,
                expectedTenantId = state.tenantId, expectedVendor = "topwise",
                lastAcceptedManifestVersion = state.lastAppliedManifestVersion,
                nowEpochSeconds = Instant.now().epochSecond
            )
        )
        check(verified.valid) { "Manifest verification failed ${verified.failureCode}" }
        val claims = requireNotNull(verified.claims)
        check(claims.approvedVendorAdapter == null) { "Manifest still lists a standalone adapter" }
        check(claims.approvedPdsVersion["package_name"] == "com.iips.dotroid")
        check(claims.approvedPdsVersion["apk_sha256"] == expectedPds)
        fun verifyDownload(hash: String) {
            require(hash.matches(Regex("[a-f0-9]{64}")))
            get("/api/v1/device/pds/mp45p/artifacts/$hash").use { response ->
                check(response.isSuccessful) { "APK download HTTP ${response.code}" }
                val digest = MessageDigest.getInstance("SHA-256")
                response.body!!.byteStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                }
                check(digest.digest().joinToString("") { "%02x".format(it) } == hash)
            }
        }
        verifyDownload(expectedPds)
        if (args.getString("pds_only") == "true") return
        val ee = requireNotNull(claims.approvedEeVersion) { "Combined EE is not approved for this device lifecycle" }
        check(ee["package_name"] == "com.dotroid.ee")
        check(ee["apk_sha256"] == expectedEe)
        verifyDownload(expectedEe)
    }
}
