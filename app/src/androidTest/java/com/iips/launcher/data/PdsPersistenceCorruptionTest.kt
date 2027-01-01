package com.iips.launcher.data

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class PdsPersistenceCorruptionTest {
    @Test
    fun inspectFileOnCorruptBytesPreservesOriginalEvidence() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "r842-pds-corrupt-diag.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        SqliteHeaderInspector.clearInitialized(file)
        file.parentFile?.mkdirs()
        file.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 9, 8, 7))
        val beforeExists = file.exists()
        val beforeLen = file.length()
        val beforeHash = sha256(file)
        val decision = PersistenceDatabaseInspector.inspectFile(file, 10, setOf(8, 9))
        val afterExists = file.exists()
        val afterHash = if (afterExists) sha256(file) else "MISSING"
        val report = "beforeExists=$beforeExists beforeLen=$beforeLen beforeHash=$beforeHash allowed=${decision.allowed} diagnostic=${decision.diagnostic} afterExists=$afterExists afterHash=$afterHash"
        File(context.cacheDir, "r842-pds-corrupt-diag.txt").writeText(report)
        assertEquals(report, PersistenceOpenPolicy.DIAG_CORRUPT, decision.diagnostic)
        assertTrue(report, afterExists && afterHash == beforeHash)
        assertEquals(beforeLen, file.length())
        file.delete()
        SqliteHeaderInspector.clearInitialized(file)
    }

    @Test
    fun missingInitializedDatabaseIsRefusedWithoutRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "r842-pds-missing.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        SqliteHeaderInspector.clearInitialized(file)
        file.parentFile?.mkdirs()
        SqliteHeaderInspector.markInitialized(file)
        val decision = PersistenceDatabaseInspector.inspectFile(file, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_MISSING, decision.diagnostic)
        assertFalse(file.exists())
        SqliteHeaderInspector.clearInitialized(file)
    }

    @Test
    fun truncatedDatabaseIsRefusedAndPreserved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "r842-pds-truncated.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        SqliteHeaderInspector.clearInitialized(file)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(40) { 0x53 })
        val before = sha256(file)
        val decision = PersistenceDatabaseInspector.inspectFile(file, 10, setOf(8, 9))
        assertEquals(PersistenceOpenPolicy.DIAG_CORRUPT, decision.diagnostic)
        assertEquals(before, sha256(file))
        file.delete()
    }

    @Test
    fun launcherDatabaseCorruptOpenPreservesBytes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (context.packageName != "com.iips.dotroid") return
        val file = context.getDatabasePath("launcher_database")
        // Do not touch an enrolled operational database. Use a disposable sibling name via inspector only.
        val disposable = context.getDatabasePath("r842-pds-launcher-corrupt.db")
        context.deleteDatabase("r842-pds-launcher-corrupt.db")
        SqliteHeaderInspector.clearInitialized(disposable)
        disposable.parentFile?.mkdirs()
        disposable.writeBytes(byteArrayOf(1, 2, 3, 4, 5, 9, 8, 7))
        val before = sha256(disposable)
        try {
            PersistenceDatabaseInspector.requireOpenAllowed(
                PersistenceDatabaseInspector.inspectFile(disposable, 10, setOf(8, 9)),
                "r842-pds-launcher-corrupt.db",
            )
            fail("corrupt launcher fixture must refuse")
        } catch (blocked: PersistenceBlockedException) {
            assertEquals(PersistenceOpenPolicy.DIAG_CORRUPT, blocked.diagnostic)
        }
        assertTrue(disposable.exists())
        assertEquals(before, sha256(disposable))
        disposable.delete()
        assertTrue(file.path.isNotEmpty())
    }

    @Test
    fun validHeaderCorruptPagesAreRefusedAndPreserved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "r842-pds-page-corrupt.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        SqliteHeaderInspector.clearInitialized(file)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
            db.execSQL("INSERT INTO t(v) VALUES ('keep')")
            db.version = 10
        }
        val bytes = file.readBytes()
        val pageSize = ((bytes[16].toInt() and 0xff) shl 8) or (bytes[17].toInt() and 0xff)
        assertTrue(file.length() >= pageSize * 2L)
        for (i in pageSize until (pageSize * 2)) {
            bytes[i] = 0xFF.toByte()
        }
        file.writeBytes(bytes)
        val before = sha256(file)
        val beforeLen = file.length()
        val decision = PersistenceDatabaseInspector.inspectFile(file, 10, setOf(8, 9))
        assertEquals(PersistenceOpenPolicy.DIAG_CORRUPT, decision.diagnostic)
        assertFalse(decision.allowed)
        assertTrue(file.exists())
        assertEquals(beforeLen, file.length())
        assertEquals(before, sha256(file))
        file.delete()
        SqliteHeaderInspector.clearInitialized(file)
    }

    @Test
    fun healthyWalDatabaseWithStaleMainHeaderVersionIsAdmitted() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "r842-pds-wal-healthy.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        SqliteHeaderInspector.clearInitialized(file)
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            db.enableWriteAheadLogging()
            db.execSQL("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
            db.execSQL("INSERT INTO t(v) VALUES ('wal-healthy')")
            db.version = 10
            val wal = File(file.path + "-wal")
            assertTrue(wal.isFile && wal.length() > 0L)
            val beforeDb = sha256(file)
            val beforeWal = sha256(wal)
            val decision = PersistenceDatabaseInspector.inspectFile(file, 10, setOf(8, 9))
            assertTrue(decision.allowed)
            assertEquals(PersistenceOpenPolicy.DIAG_OPEN, decision.diagnostic)
            assertEquals(10, decision.fromVersion)
            assertEquals(beforeDb, sha256(file))
            assertEquals(beforeWal, sha256(wal))
        } finally {
            db.close()
            context.deleteDatabase(name)
            SqliteHeaderInspector.clearInitialized(file)
        }
    }

    @Test
    fun walAssociatedCorruptionIsRefusedAndPreserved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "r842-pds-wal-corrupt.db"
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        SqliteHeaderInspector.clearInitialized(file)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.enableWriteAheadLogging()
            db.execSQL("CREATE TABLE t (id INTEGER PRIMARY KEY, v TEXT)")
            db.execSQL("INSERT INTO t(v) VALUES ('wal')")
            db.version = 10
        }
        val wal = File(file.path + "-wal")
        if (!wal.exists()) {
            wal.writeBytes(ByteArray(32) { 0x11 })
        } else {
            wal.writeBytes(ByteArray(wal.length().toInt().coerceAtLeast(32)) { 0x11 })
        }
        val beforeDb = sha256(file)
        val beforeWal = sha256(wal)
        val decision = PersistenceDatabaseInspector.inspectFile(file, 10, setOf(8, 9))
        assertFalse(decision.allowed)
        assertEquals(PersistenceOpenPolicy.DIAG_CORRUPT, decision.diagnostic)
        assertEquals(beforeDb, sha256(file))
        assertEquals(beforeWal, sha256(wal))
        file.delete()
        wal.delete()
        File(file.path + "-shm").delete()
        SqliteHeaderInspector.clearInitialized(file)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(file.readBytes())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
