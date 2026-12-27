package com.iips.launcher.network

import retrofit2.Response
import retrofit2.http.*

/**
 * Retrofit service for the Dotoid Quasar API specification.
 */
import com.iips.launcher.network.models.*

interface ConfigService {
    
    @GET
    suspend fun fetchConfig(@Url url: String): Response<okhttp3.ResponseBody>

    @POST("device/register")
    suspend fun enrollDevice(@Body request: EnrollmentRequest): Response<EnrollmentResponse>

    @POST("platform/device/institute-registration")
    suspend fun registerInstituteTerminal(
        @Body request: InstituteTerminalRegistrationRequest
    ): Response<QuasarApiEnvelope<InstituteTerminalRegistrationResponse>>

    @POST("device/pds/enroll/challenge")
    suspend fun pdsEnrollmentChallenge(
        @Body request: PdsEnrollmentChallengeRequest
    ): Response<QuasarApiEnvelope<PdsEnrollmentChallengeResponse>>

    @POST("device/pds/enroll/verify")
    suspend fun pdsEnrollmentVerify(
        @Body request: PdsEnrollmentVerifyRequest
    ): Response<QuasarApiEnvelope<PdsEnrollmentVerifyResponse>>

    /**
     * Quasar 1D.2 identity probe. 1C HEAD does not implement this path.
     * Only an explicit `device_not_registered` error_code is treated as missing.
     */
    @GET("device/pds/identity/{deviceId}")
    suspend fun pdsDeviceIdentityStatus(
        @Path("deviceId") deviceId: String,
        @Query("tenant_id") tenantId: String,
        @Header("X-Enrollment-Token") enrollmentToken: String
    ): Response<QuasarApiEnvelope<PdsDeviceIdentityStatusResponse>>

    @GET("device/pds/parameters")
    suspend fun signedParameters(
        @Query("device_id") deviceId: String,
        @Query("tenant_id") tenantId: String,
        @Header("X-Dotroid-Signature") signature: String
    ): Response<QuasarApiEnvelope<com.google.gson.JsonObject>>

    @GET("device/pds/manifest")
    suspend fun fetchPdsManifest(
        @Query("device_id") deviceId: String,
        @Query("tenant_id") tenantId: String,
        @Header("X-Dotroid-Signature") signature: String,
    ): Response<com.google.gson.JsonObject>

    @POST("device/pds/manifest/status")
    suspend fun reportPdsManifestStatus(
        @Header("X-Dotroid-Signature") signature: String,
        @Body body: okhttp3.RequestBody,
    ): Response<okhttp3.ResponseBody>

    @GET("device/policy")
    suspend fun fetchPolicy(
        @Header("Authorization") authHeader: String
    ): Response<PolicyEnvelope>

    /**
     * Path A HTTP command poll (Dotroid device JWT).
     * Server performs atomic PENDING→SENT claim. Client must still run PdsCommandGate.
     */
    @GET("device/commands")
    suspend fun pollPathACommands(
        @Header("Authorization") authHeader: String
    ): Response<List<Map<String, Any>>>

    @POST("device/commands/{commandId}/ack")
    suspend fun ackPathACommand(
        @Header("Authorization") authHeader: String,
        @Path("commandId") commandId: String,
        @Body body: Map<String, @JvmSuppressWildcards Any>
    ): Response<Map<String, Any>>

    @GET("device-fleet/device/{deviceId}/policy")
    suspend fun getDevicePolicy(
        @Path("deviceId") deviceId: String
    ): Response<PolicyEnvelope>

    /**
     * Gate F — Dotroid fleet heartbeat. Auth is device JWT only.
     * Do not send ornamental X-IIPS HMAC headers on this plane (server does not verify them).
     */
    @POST("device/heartbeat")
    suspend fun sendHeartbeat(
        @Header("Authorization") authHeader: String,
        @Body request: HeartbeatRequest
    ): Response<okhttp3.ResponseBody>

    /**
     * Gate F — batch counterpart. Body: `{ "items": [ HeartbeatRequest, ... ] }`.
     */
    @POST("device/heartbeat/batch")
    suspend fun sendHeartbeatBatch(
        @Header("Authorization") authHeader: String,
        @Body body: HeartbeatBatchRequest
    ): Response<HeartbeatBatchEnvelope>

    @POST("device/event")
    suspend fun sendEvent(
        @Header("Authorization") authHeader: String,
        @Body request: MdmEventRequest
    ): Response<okhttp3.ResponseBody>

    @POST("device/inventory")
    suspend fun reportInventory(
        @Header("Authorization") authHeader: String,
        @Header("X-IIPS-Signature") signature: String,
        @Body inventory: Map<String, Any>
    ): Response<okhttp3.ResponseBody>

    @GET("device/app-pocket/catalog")
    suspend fun fetchAppCatalog(
        @Header("Authorization") authHeader: String
    ): Response<List<AppCatalogResponse>>

    @Streaming
    @GET("device/apps/{appId}/download")
    suspend fun downloadAppPocketApk(
        @Path("appId") appId: String,
        @Header("Authorization") authHeader: String,
    ): Response<okhttp3.ResponseBody>

    @POST("device/app-pocket/audit")
    suspend fun reportAppPocketAudits(
        @Header("Authorization") authHeader: String,
        @Body audits: List<AppPocketAuditRequest>
    ): Response<okhttp3.ResponseBody>
}

