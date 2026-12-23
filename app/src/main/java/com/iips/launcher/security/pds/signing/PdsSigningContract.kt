package com.iips.launcher.security.pds.signing

/**
 * Wire contract of `com.iips.dotroid.pds.signing.IPdsRequestSigningService`. The EE repository
 * carries an identical copy (`com.dotroid.ee.app.g5.PdsSigningContract`).
 */
object PdsSigningContract {
    const val PDS_PACKAGE = "com.iips.dotroid"
    const val ACTION_BIND_REQUEST_SIGNING = "com.iips.dotroid.action.BIND_REQUEST_SIGNING"
    const val PROTOCOL_VERSION = 1

    /** The only package that may obtain device request signatures. */
    const val EE_PACKAGE = "com.dotroid.ee"

    const val K_ROUTE = "route"
    const val K_METHOD = "method"
    const val K_PATH = "path"
    const val K_QUERY = "canonical_query"
    const val K_BODY_SHA256 = "body_sha256_hex"
    const val K_TS = "timestamp_sec"
    const val K_NONCE = "nonce"

    const val K_STATUS = "status"
    const val K_DEVICE_ID = "device_id"
    const val K_TENANT_ID = "tenant_id"
    const val K_KEY_ID = "key_id"
    const val K_KEY_VERSION = "key_version"
    const val K_LIFECYCLE = "lifecycle_state"
    const val K_SPKI = "public_key_spki_b64"
    const val K_SIG = "sig_b64url"

    const val STATUS_OK = "OK"
    const val STATUS_CALLER_REJECTED = "CALLER_REJECTED"
    const val STATUS_NOT_ENROLLED = "NOT_ENROLLED"
    const val STATUS_DEVICE_NOT_ACTIVE = "DEVICE_NOT_ACTIVE"
    const val STATUS_KEY_UNAVAILABLE = "KEY_UNAVAILABLE"
    const val STATUS_KEY_STATE_INCONSISTENT = "KEY_STATE_INCONSISTENT"
    const val STATUS_REQUEST_REJECTED = "REQUEST_REJECTED"
    const val STATUS_CLOCK_SKEW = "CLOCK_SKEW"
    const val STATUS_NONCE_REUSED = "NONCE_REUSED"
    const val STATUS_CAPACITY = "CAPACITY"
    const val STATUS_INTERNAL_ERROR = "INTERNAL_ERROR"
}
