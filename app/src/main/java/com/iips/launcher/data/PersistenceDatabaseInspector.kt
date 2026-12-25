package com.iips.launcher.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
        if (!file.exists()) {
            return PersistenceOpenPolicy.decide(false, true, null, expectedVersion, supportedFromVersions)
        }
        val wal = File(file.path + "-wal")
        val journal = File(file.path + "-journal")
        val interrupted = (wal.exists() && wal.length() > 0L && file.length() == 0L) ||
            (journal.exists() && journal.length() > 0L && !canReadHeader(file))
        val version = readUserVersion(file)
        val decision = PersistenceOpenPolicy.decide(
            fileExists = true,
            readable = version != null,
            userVersion = version,
            expectedVersion = expectedVersion,
            supportedFromVersions = supportedFromVersions,
            interrupted = interrupted && version == null,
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

    private fun readUserVersion(file: File): Int? {
        return try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                db.version
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun canReadHeader(file: File): Boolean {
        return try {
            file.inputStream().use { input ->
                val header = ByteArray(16)
                input.read(header) == 16 && String(header, Charsets.US_ASCII).startsWith("SQLite format 3")
            }
        } catch (_: Exception) {
            false
        }
    }
}
