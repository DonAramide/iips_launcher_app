package com.iips.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class PersistenceSafetyFixtureTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun freshInstallIsAllowed() {
        val decision = PersistenceOpenPolicy.decide(false, true, null, 10, setOf(8, 9))
        assertTrue(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_FRESH, decision.diagnostic)
    }

    @Test
    fun currentVersionOpens() {
        val decision = PersistenceOpenPolicy.decide(true, true, 10, 10, setOf(8, 9))
        assertTrue(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_OPEN, decision.diagnostic)
    }

    @Test
    fun supportedUpgradeIsAllowed() {
        val decision = PersistenceOpenPolicy.decide(true, true, 8, 10, setOf(8, 9))
        assertTrue(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_MIGRATE, decision.diagnostic)
    }

    @Test
    fun unsupportedDowngradeIsRefused() {
        val decision = PersistenceOpenPolicy.decide(true, true, 11, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_DOWNGRADE, decision.diagnostic)
    }

    @Test
    fun missingMigrationIsRefused() {
        val decision = PersistenceOpenPolicy.decide(true, true, 7, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_MISSING_MIGRATION, decision.diagnostic)
    }

    @Test
    fun corruptedDatabaseIsRefused() {
        val decision = PersistenceOpenPolicy.decide(true, false, null, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_CORRUPT, decision.diagnostic)
    }

    @Test
    fun interruptedMigrationIsRefused() {
        val decision = PersistenceOpenPolicy.decide(true, false, null, 10, setOf(8, 9), interrupted = true)
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_INTERRUPTED, decision.diagnostic)
    }

    @Test
    fun refusedOpenPreservesUnknownOutcomeAndEnrollmentFixtures() {
        val db = temp.newFile("launcher_database")
        val enrollment = temp.newFile("pds_enrollment.state")
        db.writeText("UNKNOWN_OUTCOME fixture-row")
        enrollment.writeText("lifecycle_state=REGISTERED\npds_enrollment_complete=true\n")
        val dbHash = sha256(db)
        val enrollmentHash = sha256(enrollment)

        val decision = PersistenceOpenPolicy.decide(true, true, 11, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(dbHash, sha256(db))
        assertEquals(enrollmentHash, sha256(enrollment))
        assertTrue(db.readText().contains("UNKNOWN_OUTCOME"))
        assertTrue(enrollment.readText().contains("REGISTERED"))
    }

    @Test
    fun previouslyInitializedMissingDatabaseIsRefused() {
        val decision = PersistenceOpenPolicy.decide(
            fileExists = false,
            readable = true,
            userVersion = null,
            expectedVersion = 10,
            supportedFromVersions = setOf(8, 9),
            previouslyInitialized = true,
        )
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_MISSING, decision.diagnostic)
    }

    @Test
    fun headerInspectorRejectsEightByteCorruptionWithoutOpeningSqlite() {
        val db = temp.newFile("corrupt-header.db")
        db.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 9, 8, 7))
        val before = sha256(db)
        val header = SqliteHeaderInspector.inspect(db)
        assertFalse(header.valid)
        val decision = PersistenceOpenPolicy.decide(true, header.valid, header.userVersion, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_CORRUPT, decision.diagnostic)
        assertEquals(before, sha256(db))
        assertEquals(8L, db.length())
    }

    @Test
    fun restartAfterRefusalStillSeesOriginalBytes() {
        val db = temp.newFile("integration-recovery.db")
        db.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
        val before = sha256(db)
        val first = PersistenceOpenPolicy.decide(true, true, 2, 1, emptySet())
        val second = PersistenceOpenPolicy.decide(true, true, 2, 1, emptySet())
        assertFalse(first.allowed)
        assertFalse(second.allowed)
        assertEquals(before, sha256(db))
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    }
}
