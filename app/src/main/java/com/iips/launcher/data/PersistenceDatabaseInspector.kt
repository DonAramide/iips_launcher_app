package com.iips.launcher.data

import android.content.Context
import android.util.Log
import java.io.File

object PersistenceDatabaseInspector {
    private const val TAG = "PdsPersistence"

    fun inspect(
        context: Context,
        databaseName: String,
        expectedVersion: Int,
        supportedFromVersions: Set<Int>,
    ): PersistenceOpenPolicy.Decision {
        val file = context.getDatabasePath(databaseName)
        return inspectFile(file, expectedVersion, supportedFromVersions)
    }

    fun inspectFile(
        file: File,
        expectedVersion: Int,
        supportedFromVersions: Set<Int>,
    ): PersistenceOpenPolicy.Decision {
        val previouslyInitialized = SqliteHeaderInspector.previouslyInitialized(file)
        if (!file.exists()) {
            val decision = PersistenceOpenPolicy.decide(
                fileExists = false,
                readable = true,
                userVersion = null,
                expectedVersion = expectedVersion,
                supportedFromVersions = supportedFromVersions,
                previouslyInitialized = previouslyInitialized,
            )
            if (!decision.allowed) {
                Log.w(TAG, "open blocked name=${file.name} diagnostic=${decision.diagnostic}")
            }
            return decision
        }
        val header = SqliteHeaderInspector.inspect(file)
        val wal = File(file.path + "-wal")
        val journal = File(file.path + "-journal")
        val interrupted = (wal.exists() && wal.length() > 0L && file.length() == 0L) ||
            (journal.exists() && journal.length() > 0L && !header.valid)
        val snapshot = if (header.valid) SqliteSnapshotIntegrity.inspect(file) else SqliteSnapshotIntegrity.Result(false, null)
        val userVersion = snapshot.userVersion ?: header.userVersion
        if (!header.valid || userVersion == null || !snapshot.intact) {
            val corrupt = PersistenceOpenPolicy.Decision(
                false,
                PersistenceOpenPolicy.DIAG_CORRUPT,
                userVersion,
                expectedVersion,
            )
            Log.w(TAG, "open blocked name=${file.name} diagnostic=${corrupt.diagnostic}")
            return corrupt
        }
        val decision = PersistenceOpenPolicy.decide(
            fileExists = true,
            readable = true,
            userVersion = userVersion,
            expectedVersion = expectedVersion,
            supportedFromVersions = supportedFromVersions,
            interrupted = interrupted && !header.valid,
            previouslyInitialized = previouslyInitialized,
        )
        if (!decision.allowed) {
            Log.w(TAG, "open blocked name=${file.name} diagnostic=${decision.diagnostic} from=${decision.fromVersion} to=${decision.toVersion}")
        }
        return decision
    }

    fun requireOpenAllowed(decision: PersistenceOpenPolicy.Decision, databaseName: String) {
        if (!decision.allowed) {
            throw PersistenceBlockedException(decision.diagnostic, databaseName)
        }
    }
}
