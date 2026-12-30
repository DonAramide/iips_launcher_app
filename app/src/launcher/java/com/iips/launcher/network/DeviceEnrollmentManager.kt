package com.iips.launcher.network

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import com.iips.launcher.network.models.EnrollmentRequest
import com.iips.launcher.network.models.LocationInfo
import com.iips.launcher.security.SecurityUtils
import com.iips.launcher.security.pds.PdsAttestationForensicCapture
import com.iips.launcher.security.pds.PdsDeviceIdentityStatusKind
import com.iips.launcher.security.pds.PdsEnrollmentCoordinator
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentIdentityPolicy
import com.iips.launcher.security.pds.PdsEnrollmentProcessLock
import com.iips.launcher.security.pds.PdsEnrollmentStateStore
import com.iips.launcher.security.pds.PdsHttpEnrollmentTransport
import com.iips.launcher.security.pds.PdsHttpIdentityStatusClient
import com.iips.launcher.security.pds.PdsOnboardingEnrollmentFlow
import com.iips.launcher.security.pds.PdsPendingEnrollmentStore
import com.iips.launcher.security.pds.PdsProductionEnrollmentWiring
import com.iips.launcher.security.pds.PdsServerIdentityMissingException
import com.iips.launcher.storage.SecurePreferences
import com.iips.launcher.policy.DeviceAdminReceiver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.tasks.await
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DeviceEnrollmentManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val configService: ConfigService
) {

    suspend fun refreshHostedParametersForRegisteredDevice() {
        if (!com.iips.launcher.BuildConfig.HOSTED_STAGING) return
        PdsEnrollmentProcessLock.runExclusive {
            withContext(Dispatchers.IO) {
                if (!SecurePreferences.isRegistered(context)) return@withContext
                val stateStore = PdsEnrollmentStateStore(File(context.filesDir, "pds_enrollment.state"))
                val state = stateStore.current() ?: return@withContext
                if (!state.pdsEnrollmentComplete || !state.mdmRegistrationComplete ||
                    SecurePreferences.getDeviceId(context) != state.deviceId
                ) return@withContext
                syncParameters(stateStore)
            }
        }
    }


    private suspend fun syncParameters(stateStore: PdsEnrollmentStateStore) {
        if (!com.iips.launcher.BuildConfig.HOSTED_STAGING) return
        val state = requireNotNull(stateStore.current()) { "Missing enrollment identity" }
        require(state.tenantId == SecurePreferences.getExplicitTenantId(context)) { "Enrollment tenant mismatch" }
        val serial = requireNotNull(com.iips.launcher.security.SecurityUtils.getHardwareSerialNumber(context)) {
            "Hardware serial unavailable. Check phone permission."
        }
        val signed = com.iips.launcher.security.pds.HostedParameters.fetch(
            context, configService, state, com.iips.launcher.security.pds.PdsDeviceKeyManager(), serial, Build.MODEL
        )
        val file = android.util.AtomicFile(File(context.noBackupFilesDir, "pds_parameters.jws"))
        val stream = file.startWrite()
        try {
            stream.write(signed.toByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
        Log.i(TAG, "Signed staging parameters verified against tenant, device, model and hardware serial")
    }

    suspend fun enrollIfNeeded(enrollmentToken: String? = null, agentCode: String? = null): Boolean =
        PdsEnrollmentProcessLock.runExclusive {
            enrollIfNeededExclusive(enrollmentToken, agentCode)
        }

    private suspend fun enrollIfNeededExclusive(
        enrollmentToken: String?,
        agentCode: String?
    ): Boolean = withContext(Dispatchers.IO) {
        Log.i(TAG, "enrollIfNeeded starting (phase_6_5_4_1)")
        val stateStore = PdsEnrollmentStateStore(File(context.filesDir, "pds_enrollment.state"))
        val pdsState = stateStore.current()
        val pdsDone = pdsState?.pdsEnrollmentComplete == true
        val mdmDone = pdsState?.mdmRegistrationComplete == true
        val identityClient = PdsHttpIdentityStatusClient(configService)
        if (SecurePreferences.isRegistered(context) && mdmDone && pdsState != null && pdsDone) {
            val storedId = SecurePreferences.getDeviceId(context)
            if (!storedId.isNullOrBlank() && PdsEnrollmentIdentityPolicy.isLegacyCompatibilityIdentity(storedId)) {
                Log.w(TAG, "Existing device uses a legacy non-UUID identity; leaving operational path unchanged")
                return@withContext true
            }
            if (!storedId.isNullOrBlank() && storedId != pdsState.deviceId) {
                throw SecurityException("Stored MDM device id does not match canonical PDS UUID")
            }
            val token = enrollmentToken ?: SecurePreferences.getEnrollmentToken(context)
            if (!token.isNullOrBlank()) {
                val probe = identityClient.probeRegisteredIdentity(
                    deviceId = pdsState.deviceId,
                    tenantId = pdsState.tenantId,
                    enrollmentToken = token
                )
                if (probe.kind == PdsDeviceIdentityStatusKind.DEFINITIVELY_MISSING) {
                    throw PdsServerIdentityMissingException(pdsState.deviceId)
                }
            }
            syncParameters(stateStore)
            return@withContext true
        }
        if (SecurePreferences.isRegistered(context) && !pdsDone) {
            val storedId = SecurePreferences.getDeviceId(context)
            if (!storedId.isNullOrBlank() && PdsEnrollmentIdentityPolicy.isLegacyCompatibilityIdentity(storedId)) {
                Log.w(TAG, "Existing device uses a legacy non-UUID identity; leaving operational path unchanged")
                return@withContext true
            }
        }

        val token = enrollmentToken ?: SecurePreferences.getEnrollmentToken(context) ?: return@withContext false
        // Fail-closed: never use business-name / "default" as PDS tenant (Stage 2.5D.2).
        val tenantId = com.iips.launcher.security.pds.PdsTenantIdentity.requireExplicitTenantUuid(
            SecurePreferences.getExplicitTenantId(context)
        )

        try {
            val manufacturer = Build.MANUFACTURER
            val model = Build.MODEL
            val serial = com.iips.launcher.security.SecurityUtils.getHardwareSerialNumberWithRetry(context)
            val fingerprintHash = com.iips.launcher.security.SecurityUtils.calculateFingerprintHash(context, serial)

            val locInfo = fetchCurrentLocation(context)
            val hardware = PdsEnrollmentCrypto.HardwareAttributes(
                manufacturer = manufacturer,
                model = model,
                hardwareId = fingerprintHash,
                serialNumber = serial,
                androidVersion = Build.VERSION.RELEASE ?: "",
                sdkInt = Build.VERSION.SDK_INT.toLong(),
                buildFingerprint = Build.FINGERPRINT ?: "",
                pdsVersion = "1.0.0",
                vendor = manufacturer
            )
            val bindFile = File(context.filesDir, "pds_key_attestation.bind")
            val (keyManager, provisioner) = PdsProductionEnrollmentWiring.androidKeystoreProvisioner(
                context,
                bindFile
            )
            val coordinator = PdsEnrollmentCoordinator(
                signer = keyManager,
                provisioner = provisioner,
                stateStore = stateStore,
                transport = PdsHttpEnrollmentTransport(configService),
                identityStatus = identityClient,
                pendingStore = PdsPendingEnrollmentStore(File(context.filesDir, "pds_enrollment.pending")),
                attestationForensicDir = File(
                    context.filesDir,
                    PdsAttestationForensicCapture.STORE_DIR,
                ),
            )
            val outcome = PdsOnboardingEnrollmentFlow.execute(
                tenantId = tenantId,
                enrollmentToken = token,
                manufacturer = manufacturer,
                model = model,
                serial = serial,
                fingerprintHash = fingerprintHash,
                agentCode = agentCode,
                businessName = SecurePreferences.getBusinessName(context),
                hardware = hardware,
                pdsState = stateStore,
                pdsEnroll = { enrollToken, enrollTenant, hw ->
                    coordinator.enroll(enrollToken, enrollTenant, hw)
                },
                legacyRegister = { req ->
                    val response = configService.enrollDevice(
                        EnrollmentRequest(
                            enrollmentToken = req.enrollmentToken,
                            manufacturer = req.manufacturer,
                            model = req.model,
                            serialNumber = req.serialNumber,
                            fingerprintHash = req.fingerprintHash,
                            agentCode = req.agentCode,
                            knownDeviceId = req.knownDeviceId,
                            businessName = req.businessName,
                            latitude = locInfo?.lat,
                            longitude = locInfo?.lng,
                            location = locInfo
                        )
                    )
                    PdsOnboardingEnrollmentFlow.LegacyRegisterResult(
                        success = response.isSuccessful && response.body() != null,
                        httpCode = response.code(),
                        deviceId = response.body()?.deviceId,
                        accessToken = response.body()?.accessToken
                    )
                }
            )
            SecurePreferences.setDeviceId(context, outcome.persistedDeviceId)
            SecurePreferences.setDeviceToken(context, outcome.accessToken)
            stateStore.current()?.tenantId?.trim()?.takeIf { it.isNotEmpty() }?.let { enrolledTenant ->
                SecurePreferences.setTenantId(context, enrolledTenant)
            }
            syncParameters(stateStore)
            Log.i(TAG, "Enrollment successful: ${outcome.persistedDeviceId}")
            return@withContext true
        } catch (e: Exception) {
            Log.e(TAG, "Enrollment error", e)
            when (e) {
                is NetworkFailureException -> {
                    throw Exception("No internet connection. Please check your network connection and try again.", e)
                }
                is DeviceNotActivatedException -> {
                    throw Exception(e.message ?: "Invalid Enrollment Token. Please check the token and try again.", e)
                }
                is RateLimitExceededException -> {
                    throw Exception("Rate limit exceeded. Please wait and try again.", e)
                }
                else -> {
                    val msg = e.message ?: ""
                    if (msg.contains("Network failure", ignoreCase = true) || e is java.io.IOException) {
                        throw Exception("No internet connection. Please check your network connection and try again.", e)
                    } else {
                        throw e
                    }
                }
            }
        }
        return@withContext false
    }

    companion object {
        private const val TAG = "DeviceEnrollmentManager"
        private const val LOCATION_TIMEOUT_MS = 5_000L

        /**
         * Read, validate, and persist provisioning extras from either intent's admin extras bundle
         * or top-level intent extras.
         */
        fun extractAndPersistProvisioningExtras(context: Context, intent: Intent) {
            Log.i(TAG, "extractAndPersistProvisioningExtras — processing provisioning extras")

            // 1. Process standard PROVISIONING_ADMIN_EXTRAS_BUNDLE if present
            val extras = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                intent.getParcelableExtra<PersistableBundle>(
                    android.app.admin.DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE
                )
            } else {
                null
            }

            if (extras != null) {
                val token = extras.getString(DeviceAdminReceiver.EXTRA_ENROLLMENT_TOKEN) 
                    ?: extras.getString("enrollmentToken")
                    ?: extras.getString("enrollment_token")
                if (!token.isNullOrBlank()) {
                    SecurePreferences.setEnrollmentToken(context, token)
                    Log.i(TAG, "Stored enrollment token from bundle (redacted)")
                }

                val backendUrl = extras.getString(DeviceAdminReceiver.EXTRA_BACKEND_URL)
                    ?: extras.getString("backendUrl")
                    ?: extras.getString("backend_url")
                    ?: extras.getString("provisioning_backend_url")
                    ?: extras.getString("provisioningBackendUrl")
                if (!backendUrl.isNullOrBlank()) {
                    if (DeviceAdminReceiver.isValidBackendUrl(backendUrl)) {
                        val normalized = DeviceAdminReceiver.normalizeBackendUrl(backendUrl)
                        SecurePreferences.setProvisioningBackendUrl(context, normalized)
                        SecurePreferences.setBackendUrl(context, normalized)
                        SecurePreferences.setConfigUrl(context, normalized)
                        Log.i(TAG, "Stored normalized backendUrl from bundle to provisioning_backend_url, backend_url, and config_url: $normalized")
                    } else {
                        Log.e(TAG, "Invalid backend_url from bundle rejected: $backendUrl")
                    }
                }

                val agentCode = extras.getString("agent_code") ?: extras.getString("agentCode")
                    ?: extras.getString("institute_code") ?: extras.getString("institution_code")
                if (!agentCode.isNullOrBlank()) {
                    SecurePreferences.setAgentCode(context, agentCode)
                    Log.i(TAG, "Stored agent_code from bundle: $agentCode")
                }

                val tenantId = extras.getString(DeviceAdminReceiver.EXTRA_TENANT_ID)
                    ?: extras.getString("tenant_id")
                    ?: extras.getString("tenantId")
                if (!tenantId.isNullOrBlank()) {
                    SecurePreferences.setTenantId(context, tenantId)
                    Log.d(TAG, "Stored tenant_id from bundle: $tenantId")
                }

                val policyGroupId = extras.getString(DeviceAdminReceiver.EXTRA_POLICY_GROUP_ID)
                    ?: extras.getString("policyGroupId")
                if (!policyGroupId.isNullOrBlank()) {
                    SecurePreferences.setPolicyGroupId(context, policyGroupId)
                    Log.d(TAG, "Stored policy_group_id from bundle: $policyGroupId")
                }

                val businessName = extras.getString("business_name") ?: extras.getString("businessName")
                if (!businessName.isNullOrBlank()) {
                    SecurePreferences.setBusinessName(context, businessName)
                    Log.i(TAG, "Stored business_name from bundle: $businessName")
                }
            } else {
                Log.d(TAG, "No PROVISIONING_ADMIN_EXTRAS_BUNDLE found in intent")
            }

            // 2. Process top-level intent extras as fallback/alternative
            val topToken = intent.getStringExtra("enrollment_token") ?: intent.getStringExtra("enrollmentToken")
            if (!topToken.isNullOrBlank()) {
                SecurePreferences.setEnrollmentToken(context, topToken)
                Log.i(TAG, "Stored top-level enrollment token (redacted)")
            }

            val topBusinessName = intent.getStringExtra("business_name") ?: intent.getStringExtra("businessName")
            if (!topBusinessName.isNullOrBlank()) {
                SecurePreferences.setBusinessName(context, topBusinessName)
                Log.i(TAG, "Stored top-level business_name: $topBusinessName")
            }

            val topBackendUrl = intent.getStringExtra("backend_url") 
                ?: intent.getStringExtra("backendUrl")
                ?: intent.getStringExtra("provisioning_backend_url")
                ?: intent.getStringExtra("provisioningBackendUrl")
            if (!topBackendUrl.isNullOrBlank()) {
                if (DeviceAdminReceiver.isValidBackendUrl(topBackendUrl)) {
                    val normalized = DeviceAdminReceiver.normalizeBackendUrl(topBackendUrl)
                    SecurePreferences.setProvisioningBackendUrl(context, normalized)
                    SecurePreferences.setBackendUrl(context, normalized)
                    SecurePreferences.setConfigUrl(context, normalized)
                    Log.i(TAG, "Stored top-level normalized backendUrl to provisioning_backend_url, backend_url, and config_url: $normalized")
                } else {
                    Log.e(TAG, "Invalid top-level backend_url rejected: $topBackendUrl")
                }
            }

            val topAgentCode = intent.getStringExtra("agent_code") ?: intent.getStringExtra("agentCode")
                ?: intent.getStringExtra("institute_code") ?: intent.getStringExtra("institution_code")
            if (!topAgentCode.isNullOrBlank()) {
                SecurePreferences.setAgentCode(context, topAgentCode)
                Log.i(TAG, "Stored top-level agent_code: $topAgentCode")
            }

            val topTenantId = intent.getStringExtra("tenant_id") ?: intent.getStringExtra("tenantId")
            if (!topTenantId.isNullOrBlank()) {
                SecurePreferences.setTenantId(context, topTenantId)
                Log.d(TAG, "Stored top-level tenant_id: $topTenantId")
            }

            val topPolicyGroupId = intent.getStringExtra("policy_group_id") ?: intent.getStringExtra("policyGroupId")
            if (!topPolicyGroupId.isNullOrBlank()) {
                SecurePreferences.setPolicyGroupId(context, topPolicyGroupId)
                Log.d(TAG, "Stored top-level policy_group_id: $topPolicyGroupId")
            }
        }
    }

    private suspend fun fetchCurrentLocation(context: Context): LocationInfo? {
        // MP45P / OEM POS builds may hang indefinitely on FusedLocationProvider
        // Tasks without a timeout, which blocks PDS enrollment before challenge.
        try {
            val fusedLocationClient = LocationServices.getFusedLocationProviderClient(context)
            val location = withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
                fusedLocationClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
            }
            if (location != null) {
                return LocationInfo(location.latitude, location.longitude)
            }
            val lastKnown = withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
                fusedLocationClient.lastLocation.await()
            }
            if (lastKnown != null) {
                return LocationInfo(lastKnown.latitude, lastKnown.longitude)
            }
        } catch (e: SecurityException) {
            // Ignore
        } catch (e: Exception) {
            // Ignore
        }

        // Fallback: LocationManager
        try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
            val providers = lm.getProviders(true)
            for (provider in providers) {
                val loc = lm.getLastKnownLocation(provider)
                if (loc != null) {
                    return LocationInfo(loc.latitude, loc.longitude)
                }
            }
        } catch (e: SecurityException) {
            // Ignore
        } catch (e: Exception) {
            // Ignore
        }
        return null
    }
}
