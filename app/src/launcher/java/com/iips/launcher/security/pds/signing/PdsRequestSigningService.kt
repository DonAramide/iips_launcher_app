package com.iips.launcher.security.pds.signing

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import com.iips.dotroid.pds.signing.IPdsRequestSigningService
import com.iips.launcher.BuildConfig
import com.iips.launcher.install.InstallVerificationEngine
import com.iips.launcher.security.pds.PdsDeviceKeyManager
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import java.io.File
import java.security.MessageDigest

/**
 * Binder front of [PdsCardRequestSigningCore]. The device key never leaves this process: callers
 * send a body digest and receive a signature. Every transaction re-authenticates the calling UID.
 */
class PdsRequestSigningService : Service() {
    private lateinit var core: PdsCardRequestSigningCore
    private lateinit var binding: PdsEnrollmentBindingCore
    private lateinit var lifecycle: PdsLifecycleRefreshCore
    private lateinit var engineering: PdsEngineeringTestCore
    private lateinit var callers: PdsSigningCallerAuthenticator

    override fun onCreate() {
        super.onCreate()
        val stateFile = File(filesDir, InstallVerificationEngine.ENROLLMENT_STATE_FILE)
        val signer = PdsDeviceKeyManager()
        val enrollmentStore = { PdsEnrollmentStateStore(stateFile) }
        val enrollment = { enrollmentStore().current() }
        core = PdsCardRequestSigningCore(
            enrollmentState = enrollment,
            signer = signer,
        )
        binding = PdsEnrollmentBindingCore(
            enrollmentState = enrollment,
            signer = signer,
            fetcher = PdsQuasarBindingFetcher(BuildConfig.DEFAULT_SERVER_URL),
        )
        lifecycle = PdsLifecycleRefreshCore(
            storeProvider = enrollmentStore,
            signer = signer,
            fetcher = PdsQuasarBindingFetcher(BuildConfig.DEFAULT_SERVER_URL),
        )
        engineering = PdsEngineeringTestCore(
            enrollmentState = enrollment,
            signer = signer,
            fetcher = PdsQuasarBindingFetcher(BuildConfig.DEFAULT_SERVER_URL),
        )
        callers = PdsSigningCallerAuthenticator(
            PdsSigningCallerAuthenticator.parsePins(BuildConfig.PDS_EE_SIGNER_SHA256),
            AndroidPdsCallerIdentityLookup(applicationContext),
        )
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (intent?.action == PdsSigningContract.ACTION_BIND_REQUEST_SIGNING) binder else null

    private fun callerAllowed(): Boolean = callers.authenticate(Binder.getCallingUid()) is PdsCallerDecision.Allowed

    private fun status(value: String) = Bundle().apply { putString(PdsSigningContract.K_STATUS, value) }

    private val binder = object : IPdsRequestSigningService.Stub() {
        override fun protocolVersion(): Int = if (callerAllowed()) PdsSigningContract.PROTOCOL_VERSION else -1

        override fun identityStatus(): Bundle {
            if (!callerAllowed()) return status(PdsSigningContract.STATUS_CALLER_REJECTED)
            val id = core.identity()
            return status(id.status).apply {
                if (id.status == PdsSigningContract.STATUS_OK) {
                    putString(PdsSigningContract.K_DEVICE_ID, id.deviceId)
                    putString(PdsSigningContract.K_TENANT_ID, id.tenantId)
                    putString(PdsSigningContract.K_KEY_ID, id.keyId)
                    putLong(PdsSigningContract.K_KEY_VERSION, id.keyVersion)
                    putString(PdsSigningContract.K_LIFECYCLE, id.lifecycleState)
                    putString(PdsSigningContract.K_SPKI, id.publicKeySpkiB64)
                }
            }
        }

        override fun signCardRequest(request: Bundle?): Bundle {
            if (!callerAllowed()) return status(PdsSigningContract.STATUS_CALLER_REJECTED)
            val r = request ?: return status(PdsSigningContract.STATUS_REQUEST_REJECTED)
            val parsed = PdsCardRequestSigningCore.Request(
                route = r.getString(PdsSigningContract.K_ROUTE).orEmpty(),
                method = r.getString(PdsSigningContract.K_METHOD).orEmpty(),
                path = r.getString(PdsSigningContract.K_PATH).orEmpty(),
                canonicalQuery = r.getString(PdsSigningContract.K_QUERY).orEmpty(),
                bodySha256Hex = r.getString(PdsSigningContract.K_BODY_SHA256).orEmpty(),
                timestampSec = r.getLong(PdsSigningContract.K_TS, -1L),
                nonce = r.getString(PdsSigningContract.K_NONCE).orEmpty(),
            )
            return when (val result = core.sign(parsed)) {
                is PdsCardRequestSigningCore.Result.Refused -> status(result.status)
                is PdsCardRequestSigningCore.Result.Signed -> status(PdsSigningContract.STATUS_OK).apply {
                    putString(PdsSigningContract.K_DEVICE_ID, result.deviceId)
                    putString(PdsSigningContract.K_KEY_ID, result.keyId)
                    putLong(PdsSigningContract.K_KEY_VERSION, result.keyVersion)
                    putString(PdsSigningContract.K_SIG, result.signatureB64Url)
                    putString(PdsSigningContract.K_SPKI, result.publicKeySpkiB64)
                }
            }
        }

        override fun enrollmentBinding(request: Bundle?): Bundle =
            bindingBundle(request) { nonce ->
                refreshLifecycleQuietly()
                binding.enrollmentBinding(nonce)
            }

        override fun terminalAssignment(request: Bundle?): Bundle =
            bindingBundle(request) { nonce ->
                refreshLifecycleQuietly()
                binding.terminalAssignment(nonce)
            }

        override fun terminalPaymentConfiguration(request: Bundle?): Bundle =
            bindingBundle(request) { nonce ->
                refreshLifecycleQuietly()
                binding.terminalPaymentConfiguration(nonce)
            }

        override fun restrictedTerminalConfiguration(request: Bundle?): Bundle =
            bindingBundle(request) { nonce ->
                refreshLifecycleQuietly()
                binding.restrictedTerminalConfiguration(nonce)
            }

        override fun lifecycleRefresh(request: Bundle?): Bundle =
            bindingBundle(request, refreshFirst = false) { nonce -> lifecycle.refresh(nonce) }

        override fun engineeringTestTransaction(request: Bundle?): Bundle {
            if (!callerAllowed()) return status(PdsSigningContract.STATUS_CALLER_REJECTED)
            val nonce = request?.getString(PdsSigningContract.K_NONCE).orEmpty()
            val requestId = request?.getString("request_id").orEmpty()
            val amountMinor = request?.getLong("amount_minor", -1L) ?: -1L
            val currency = request?.getString("currency").orEmpty().ifBlank { "NGN" }
            return when (val result = engineering.submit(nonce, requestId, amountMinor, currency)) {
                is PdsEnrollmentBindingCore.Result.Refused -> status(result.status)
                is PdsEnrollmentBindingCore.Result.Bound -> status(PdsSigningContract.STATUS_OK).apply {
                    result.fields.forEach { (k, v) -> putString(k, v) }
                    putString(PdsSigningContract.K_SIG, result.signatureB64Url)
                    putString(PdsSigningContract.K_SPKI, result.publicKeySpkiB64)
                }
            }
        }

        override fun engineeringTestTransactionStatus(request: Bundle?): Bundle {
            if (!callerAllowed()) return status(PdsSigningContract.STATUS_CALLER_REJECTED)
            val nonce = request?.getString(PdsSigningContract.K_NONCE).orEmpty()
            val requestId = request?.getString("request_id").orEmpty()
            return when (val result = engineering.status(nonce, requestId)) {
                is PdsEnrollmentBindingCore.Result.Refused -> status(result.status)
                is PdsEnrollmentBindingCore.Result.Bound -> status(PdsSigningContract.STATUS_OK).apply {
                    result.fields.forEach { (k, v) -> putString(k, v) }
                    putString(PdsSigningContract.K_SIG, result.signatureB64Url)
                    putString(PdsSigningContract.K_SPKI, result.publicKeySpkiB64)
                }
            }
        }

        private fun refreshLifecycleQuietly() {
            val nonce = java.util.UUID.randomUUID().toString().replace("-", "") + "rf"
            runCatching { lifecycle.refresh(nonce) }
        }

        private fun bindingBundle(
            request: Bundle?,
            refreshFirst: Boolean = false,
            call: (String) -> PdsEnrollmentBindingCore.Result,
        ): Bundle {
            if (!callerAllowed()) return status(PdsSigningContract.STATUS_CALLER_REJECTED)
            val nonce = request?.getString(PdsSigningContract.K_NONCE).orEmpty()
            if (refreshFirst) refreshLifecycleQuietly()
            return when (val result = call(nonce)) {
                is PdsEnrollmentBindingCore.Result.Refused -> status(result.status)
                is PdsEnrollmentBindingCore.Result.Bound -> status(PdsSigningContract.STATUS_OK).apply {
                    result.fields.forEach { (k, v) -> putString(k, v) }
                    putString(PdsSigningContract.K_SIG, result.signatureB64Url)
                    putString(PdsSigningContract.K_SPKI, result.publicKeySpkiB64)
                }
            }
        }
    }
}

/** PackageManager lookups for API 26/27 (GET_SIGNATURES) and API 28+ (GET_SIGNING_CERTIFICATES). */
class AndroidPdsCallerIdentityLookup(private val context: Context) : PdsCallerIdentityLookup {
    override fun packagesForUid(uid: Int): List<String>? =
        context.packageManager.getPackagesForUid(uid)?.toList()

    @Suppress("DEPRECATION")
    override fun signerSha256Digests(packageName: String): List<String>? {
        val pm = context.packageManager
        val certs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
        } ?: return null
        return certs.map { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }
}
