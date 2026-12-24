package com.iips.launcher.security.pds.signing

import com.iips.launcher.security.pds.PdsDeviceKeySigner
import com.iips.launcher.security.pds.PdsEnrollmentCrypto
import com.iips.launcher.security.pds.PdsEnrollmentStateStore

/**
 * Signs Quasar G5 `pds-req-v1` transcripts for the EE with the enrolled device key.
 *
 * The PDS is not a general signing oracle: it signs only POST requests to the seven G5 card
 * paths, with an empty query, a 64-hex body digest (the body itself, which may carry card data,
 * never reaches the PDS), a timestamp within [maxClockDeltaSec] of the device clock and a nonce it
 * has not signed before. Device id and key id always come from the PDS's own enrolled state, and
 * only an ACTIVE identity whose Keystore key matches the enrolled fingerprint signs.
 */
class PdsCardRequestSigningCore(
    private val enrollmentState: () -> PdsEnrollmentStateStore.EnrollmentState?,
    private val signer: PdsDeviceKeySigner,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val maxClockDeltaSec: Long = 30L,
    private val nonceRetentionSec: Long = 840L,
    private val maxRetainedNonces: Int = 10_000,
) {
    data class Request(
        val route: String,
        val method: String,
        val path: String,
        val canonicalQuery: String,
        val bodySha256Hex: String,
        val timestampSec: Long,
        val nonce: String,
    )

    sealed class Result {
        data class Signed(
            val deviceId: String,
            val keyId: String,
            val keyVersion: Long,
            val signatureB64Url: String,
            val publicKeySpkiB64: String,
        ) : Result()

        data class Refused(val status: String) : Result()
    }

    data class Identity(
        val status: String,
        val deviceId: String? = null,
        val tenantId: String? = null,
        val keyId: String? = null,
        val keyVersion: Long = 0L,
        val lifecycleState: String? = null,
        val publicKeySpkiB64: String? = null,
    )

    private sealed class Enrolled {
        data class Ok(val state: PdsEnrollmentStateStore.EnrollmentState, val spki: String) : Enrolled()
        data class Fail(val status: String) : Enrolled()
    }

    private val signedNonces = LinkedHashMap<String, Long>()

    fun identity(): Identity = when (val e = loadEnrolled()) {
        is Enrolled.Fail -> Identity(e.status)
        is Enrolled.Ok -> Identity(
            status = PdsSigningContract.STATUS_OK,
            deviceId = e.state.deviceId,
            tenantId = e.state.tenantId,
            keyId = e.state.deviceKeyId,
            keyVersion = e.state.keyVersion,
            lifecycleState = e.state.lifecycleState,
            publicKeySpkiB64 = e.spki,
        )
    }

    fun sign(request: Request): Result {
        if (!requestAllowed(request)) return Result.Refused(PdsSigningContract.STATUS_REQUEST_REJECTED)
        val nowSec = Math.floorDiv(clockEpochMs(), 1000L)
        if (Math.abs(nowSec - request.timestampSec) > maxClockDeltaSec) {
            return Result.Refused(PdsSigningContract.STATUS_CLOCK_SKEW)
        }
        val enrolled = when (val e = loadEnrolled()) {
            is Enrolled.Fail -> return Result.Refused(e.status)
            is Enrolled.Ok -> e
        }
        if (enrolled.state.lifecycleState != ACTIVE) return Result.Refused(PdsSigningContract.STATUS_DEVICE_NOT_ACTIVE)
        reserveNonce(request.nonce, nowSec)?.let { return Result.Refused(it) }

        val transcript = PdsEnrollmentCrypto.buildDeviceRequestSigningBytesFromBodyHash(
            method = request.method,
            path = request.path,
            canonicalQuery = request.canonicalQuery,
            bodySha256Hex = request.bodySha256Hex,
            deviceId = enrolled.state.deviceId,
            keyId = enrolled.state.deviceKeyId,
            timestampSec = request.timestampSec,
            nonce = request.nonce,
        )
        val signature = runCatching { signer.signPayload(transcript) }.getOrNull()
            ?: return Result.Refused(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        return Result.Signed(
            deviceId = enrolled.state.deviceId,
            keyId = enrolled.state.deviceKeyId,
            keyVersion = enrolled.state.keyVersion,
            signatureB64Url = signature,
            publicKeySpkiB64 = enrolled.spki,
        )
    }

    private fun loadEnrolled(): Enrolled {
        val state = try {
            enrollmentState()
        } catch (_: Exception) {
            return Enrolled.Fail(PdsSigningContract.STATUS_INTERNAL_ERROR)
        } ?: return Enrolled.Fail(PdsSigningContract.STATUS_NOT_ENROLLED)
        if (!state.pdsEnrollmentComplete || state.deviceId.isBlank() || state.deviceKeyId.isBlank()) {
            return Enrolled.Fail(PdsSigningContract.STATUS_NOT_ENROLLED)
        }
        val keyFingerprint = runCatching { signer.publicKeyFingerprintSha256() }.getOrNull()
            ?: return Enrolled.Fail(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        if (state.publicKeyFingerprintSha256.isBlank() ||
            !keyFingerprint.equals(state.publicKeyFingerprintSha256.trim(), ignoreCase = true)
        ) {
            return Enrolled.Fail(PdsSigningContract.STATUS_KEY_STATE_INCONSISTENT)
        }
        val spki = runCatching { signer.publicKeySpkiB64() }.getOrNull()
            ?: return Enrolled.Fail(PdsSigningContract.STATUS_KEY_UNAVAILABLE)
        return Enrolled.Ok(state, spki)
    }

    @Synchronized
    private fun reserveNonce(nonce: String, nowSec: Long): String? {
        val it = signedNonces.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value <= nowSec) it.remove() else break
        }
        if (signedNonces.containsKey(nonce)) return PdsSigningContract.STATUS_NONCE_REUSED
        if (signedNonces.size >= maxRetainedNonces) return PdsSigningContract.STATUS_CAPACITY
        signedNonces[nonce] = nowSec + nonceRetentionSec
        return null
    }

    companion object {
        private const val ACTIVE = "ACTIVE"
        private val BODY_SHA256 = Regex("^[0-9a-f]{64}$")
        private val NONCE = Regex("^[A-Za-z0-9_-]{22,128}$")
        private val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

        /** G5 route -> allowed request paths (Quasar `PosDeviceAuthRoute`). */
        private val ROUTE_PATHS: Map<String, Set<String>> = mapOf(
            "card_transaction" to setOf("/api/v1/pos/card-transaction"),
            "iso_exchange" to setOf("/api/v1/pos/iso8583/exchange"),
            "icc_create" to setOf("/api/v1/pos/icc-data"),
            "mpos_backup" to setOf("/api/v1/pos/transactionFromMpos"),
            "intellifin_terminal" to setOf("/api/v1/pos/intellifin/prep", "/api/v1/pos/intellifin/callhome"),
            "card_status" to setOf("/api/v1/pos/card-transaction/status"),
            "transaction_events" to setOf("/api/v1/pos/transaction-events"),
            "recovery_discover" to setOf("/api/v1/pos/recovery/discover"),
            "recovery_status" to setOf("/api/v1/pos/recovery/status"),
        )
        private const val ICC_INVALIDATE_PREFIX = "/api/v1/pos/icc-data/"
        private const val ICC_INVALIDATE_SUFFIX = "/invalidate"

        fun pathAllowed(route: String, path: String): Boolean {
            if (route == "icc_invalidate") {
                if (!path.startsWith(ICC_INVALIDATE_PREFIX) || !path.endsWith(ICC_INVALIDATE_SUFFIX)) return false
                val token = path.substring(ICC_INVALIDATE_PREFIX.length, path.length - ICC_INVALIDATE_SUFFIX.length)
                return UUID.matches(token)
            }
            return ROUTE_PATHS[route]?.contains(path) == true
        }

        fun requestAllowed(r: Request): Boolean =
            r.method == "POST" &&
                r.canonicalQuery.isEmpty() &&
                pathAllowed(r.route, r.path) &&
                BODY_SHA256.matches(r.bodySha256Hex) &&
                NONCE.matches(r.nonce) &&
                r.timestampSec in 1..999_999_999_999L
    }
}
