package com.iips.launcher.security.pds.signing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdsSigningCallerAuthenticatorTest {

    private val labCert = "da2fed50eb64056e4a54b2005b5fab6e631ffbe7d721a665f57e95d066a9bb1c"
    private val otherCert = "1111111111111111111111111111111111111111111111111111111111111111"

    private class Lookup(
        val uids: Map<Int, List<String>>,
        val signers: Map<String, List<String>>,
    ) : PdsCallerIdentityLookup {
        override fun packagesForUid(uid: Int) = uids[uid]
        override fun signerSha256Digests(packageName: String) = signers[packageName]
    }

    private fun auth(pins: Set<String>, lookup: Lookup) = PdsSigningCallerAuthenticator(pins, lookup)

    private val standard = Lookup(
        uids = mapOf(
            10100 to listOf("com.dotroid.ee"),
            10101 to listOf("com.dotroid.ee.integrationlab"),
            10102 to listOf("com.example.other"),
        ),
        signers = mapOf(
            "com.dotroid.ee" to listOf(labCert),
            "com.dotroid.ee.integrationlab" to listOf(labCert),
            "com.example.other" to listOf(otherCert),
        ),
    )

    @Test
    fun eeWithPinnedSignerIsAllowed() {
        val d = auth(setOf(labCert), standard).authenticate(10100)
        assertEquals(PdsCallerDecision.Allowed(10100, "com.dotroid.ee"), d)
    }

    @Test
    fun appAWithTheSameLabCertificateIsRejected() {
        val d = auth(setOf(labCert), standard).authenticate(10101)
        assertEquals(PdsCallerDecision.Rejected("package_not_allowed"), d)
    }

    @Test
    fun unrelatedAppIsRejectedEvenIfItsCertIsPinned() {
        val d = auth(setOf(labCert, otherCert), standard).authenticate(10102)
        assertEquals(PdsCallerDecision.Rejected("package_not_allowed"), d)
    }

    @Test
    fun eePackageNameWithUnpinnedCertificateIsRejected() {
        val lookup = Lookup(mapOf(1 to listOf("com.dotroid.ee")), mapOf("com.dotroid.ee" to listOf(otherCert)))
        assertEquals(PdsCallerDecision.Rejected("signer_not_pinned"), auth(setOf(labCert), lookup).authenticate(1))
    }

    @Test
    fun everySignerMustBePinned() {
        val lookup = Lookup(mapOf(1 to listOf("com.dotroid.ee")), mapOf("com.dotroid.ee" to listOf(labCert, otherCert)))
        assertEquals(PdsCallerDecision.Rejected("signer_not_pinned"), auth(setOf(labCert), lookup).authenticate(1))
    }

    @Test
    fun sharedUserIdContainingEeIsRejected() {
        val lookup = Lookup(
            mapOf(1 to listOf("com.dotroid.ee", "com.dotroid.ee.integrationlab")),
            mapOf("com.dotroid.ee" to listOf(labCert), "com.dotroid.ee.integrationlab" to listOf(labCert)),
        )
        assertEquals(PdsCallerDecision.Rejected("uid_not_single_package"), auth(setOf(labCert), lookup).authenticate(1))
    }

    @Test
    fun emptyPinSetRejectsEveryCaller() {
        assertEquals(PdsCallerDecision.Rejected("no_ee_signer_pinned"), auth(emptySet(), standard).authenticate(10100))
        assertEquals(
            PdsCallerDecision.Rejected("no_ee_signer_pinned"),
            auth(PdsSigningCallerAuthenticator.parsePins(""), standard).authenticate(10100),
        )
    }

    @Test
    fun malformedPinsAreIgnoredAndFailClosed() {
        assertEquals(
            PdsCallerDecision.Rejected("no_ee_signer_pinned"),
            auth(setOf("not-a-digest", labCert.substring(2)), standard).authenticate(10100),
        )
        assertEquals(setOf(labCert), PdsSigningCallerAuthenticator.parsePins(" ${labCert.uppercase()} ,bogus,"))
    }

    @Test
    fun unknownOrInvalidUidIsRejected() {
        assertEquals(PdsCallerDecision.Rejected("uid_lookup_failed"), auth(setOf(labCert), standard).authenticate(4242))
        assertEquals(PdsCallerDecision.Rejected("invalid_uid"), auth(setOf(labCert), standard).authenticate(-1))
    }

    @Test
    fun lookupFailuresFailClosed() {
        val throwing = object : PdsCallerIdentityLookup {
            override fun packagesForUid(uid: Int): List<String>? = throw SecurityException("boom")
            override fun signerSha256Digests(packageName: String): List<String>? = null
        }
        val d1 = PdsSigningCallerAuthenticator(setOf(labCert), throwing).authenticate(1)
        assertEquals(PdsCallerDecision.Rejected("uid_lookup_failed"), d1)
        val noSigners = Lookup(mapOf(1 to listOf("com.dotroid.ee")), emptyMap())
        assertEquals(PdsCallerDecision.Rejected("signer_lookup_failed"), auth(setOf(labCert), noSigners).authenticate(1))
    }

    @Test
    fun contractNamesMatchTheEeClient() {
        assertEquals("com.dotroid.ee", PdsSigningContract.EE_PACKAGE)
        assertEquals("com.iips.dotroid", PdsSigningContract.PDS_PACKAGE)
        assertEquals("com.iips.dotroid.action.BIND_REQUEST_SIGNING", PdsSigningContract.ACTION_BIND_REQUEST_SIGNING)
        assertEquals(1, PdsSigningContract.PROTOCOL_VERSION)
        assertTrue(PdsSigningContract.EE_PACKAGE != "com.dotroid.ee.integrationlab")
    }
}
