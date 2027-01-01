package com.iips.launcher.security.pds.signing

import java.util.Locale

interface PdsCallerIdentityLookup {
    fun packagesForUid(uid: Int): List<String>?
    fun signerSha256Digests(packageName: String): List<String>?
}

sealed class PdsCallerDecision {
    data class Allowed(val uid: Int, val packageName: String) : PdsCallerDecision()
    data class Rejected(val reason: String) : PdsCallerDecision()
}

/**
 * Authenticates the Binder caller of the request-signing service from the kernel calling UID.
 *
 * A signature-level permission cannot be used: PDS and EE are signed by different release
 * signers, and in LAB the Pay App (App A, `com.dotroid.ee.integrationlab`) shares the EE's debug
 * certificate. So the caller must be exactly [PdsSigningContract.EE_PACKAGE] (one package on its
 * UID, no sharedUserId) AND every one of its signing certificates must be pinned. An empty pin set
 * rejects every caller.
 */
class PdsSigningCallerAuthenticator(
    eeSignerSha256Pins: Set<String>,
    private val lookup: PdsCallerIdentityLookup,
    private val allowedPackage: String = PdsSigningContract.EE_PACKAGE,
) {
    private val pins: Set<String> = eeSignerSha256Pins
        .map { it.trim().lowercase(Locale.ROOT) }
        .filter { SHA256_HEX.matches(it) }
        .toSet()

    fun authenticate(callingUid: Int): PdsCallerDecision {
        if (pins.isEmpty()) return PdsCallerDecision.Rejected("no_ee_signer_pinned")
        if (callingUid < 0) return PdsCallerDecision.Rejected("invalid_uid")
        val packages = runCatching { lookup.packagesForUid(callingUid) }.getOrNull()
            ?: return PdsCallerDecision.Rejected("uid_lookup_failed")
        if (packages.size != 1) return PdsCallerDecision.Rejected("uid_not_single_package")
        val pkg = packages.single().trim()
        if (pkg != allowedPackage) return PdsCallerDecision.Rejected("package_not_allowed")
        val digests = runCatching { lookup.signerSha256Digests(pkg) }.getOrNull()
            ?.map { it.trim().lowercase(Locale.ROOT) }
        if (digests.isNullOrEmpty()) return PdsCallerDecision.Rejected("signer_lookup_failed")
        if (!digests.all { it in pins }) return PdsCallerDecision.Rejected("signer_not_pinned")
        return PdsCallerDecision.Allowed(callingUid, pkg)
    }

    companion object {
        private val SHA256_HEX = Regex("^[0-9a-f]{64}$")

        fun parsePins(spec: String): Set<String> =
            spec.split(',').map { it.trim().lowercase(Locale.ROOT) }.filter { SHA256_HEX.matches(it) }.toSet()
    }
}
