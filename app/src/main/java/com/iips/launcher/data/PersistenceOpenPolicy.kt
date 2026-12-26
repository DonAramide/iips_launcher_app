package com.iips.launcher.data

/**
 * Fail-closed database open policy. Missing migrations and downgrades refuse the open.
 * The existing database file is never deleted by this policy.
 */
object PersistenceOpenPolicy {
    const val DIAG_FRESH = "DB_FRESH"
    const val DIAG_OPEN = "DB_OPEN_CURRENT"
    const val DIAG_MIGRATE = "DB_MIGRATE"
    const val DIAG_DOWNGRADE = "DB_REFUSE_DOWNGRADE"
    const val DIAG_MISSING_MIGRATION = "DB_REFUSE_MISSING_MIGRATION"
    const val DIAG_CORRUPT = "DB_REFUSE_CORRUPT"
    const val DIAG_INTERRUPTED = "DB_REFUSE_INTERRUPTED"
    const val DIAG_MISSING = "DB_REFUSE_MISSING"

    data class Decision(
        val allowed: Boolean,
        val diagnostic: String,
        val fromVersion: Int?,
        val toVersion: Int,
    )

    fun decide(
        fileExists: Boolean,
        readable: Boolean,
        userVersion: Int?,
        expectedVersion: Int,
        supportedFromVersions: Set<Int>,
        interrupted: Boolean = false,
        previouslyInitialized: Boolean = false,
    ): Decision {
        if (!fileExists) {
            return if (previouslyInitialized) {
                Decision(false, DIAG_MISSING, null, expectedVersion)
            } else {
                Decision(true, DIAG_FRESH, null, expectedVersion)
            }
        }
        if (interrupted) {
            return Decision(false, DIAG_INTERRUPTED, userVersion, expectedVersion)
        }
        if (!readable || userVersion == null) {
            return Decision(false, DIAG_CORRUPT, userVersion, expectedVersion)
        }
        if (userVersion == expectedVersion) {
            return Decision(true, DIAG_OPEN, userVersion, expectedVersion)
        }
        if (userVersion > expectedVersion) {
            return Decision(false, DIAG_DOWNGRADE, userVersion, expectedVersion)
        }
        return if (userVersion in supportedFromVersions) {
            Decision(true, DIAG_MIGRATE, userVersion, expectedVersion)
        } else {
            Decision(false, DIAG_MISSING_MIGRATION, userVersion, expectedVersion)
        }
    }
}

class PersistenceBlockedException(
    val diagnostic: String,
    val databaseName: String,
) : IllegalStateException("database_open_blocked name=$databaseName diagnostic=$diagnostic")
