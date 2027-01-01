package com.iips.launcher.data

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Non-destructive structural check. Copies the operational database and any
 * WAL/SHM siblings into a disposable snapshot, inspects only the snapshot,
 * then deletes the snapshot. Original bytes are never opened or rewritten.
 *
 * SQLite may leave the main-file header user_version stale until checkpoint.
 * The snapshot applies WAL, so its PRAGMA user_version is authoritative.
 */
object SqliteSnapshotIntegrity {
    data class Result(
        val intact: Boolean,
        val userVersion: Int?,
    )

    fun isStructurallyIntact(original: File): Boolean = inspect(original).intact

    fun inspect(original: File): Result {
        if (!original.isFile) return Result(false, null)
        if (!walLooksValid(original)) return Result(false, null)
        val parent = original.parentFile ?: return Result(false, null)
        val snapDir = File(parent, ".nd-inspect")
        val snap = File(snapDir, original.name)
        return try {
            snapDir.mkdirs()
            original.copyTo(snap, overwrite = true)
            copySibling(original, snap, "-wal")
            copySibling(original, snap, "-shm")
            copySibling(original, snap, "-journal")
            SQLiteDatabase.openDatabase(
                snap.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE,
                NonDestructiveDatabaseErrorHandler(),
            ).use { db ->
                val intact = db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                    cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
                }
                val userVersion = db.rawQuery("PRAGMA user_version", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else null
                }
                Result(intact && userVersion != null, userVersion)
            }
        } catch (_: Exception) {
            Result(false, null)
        } finally {
            snap.delete()
            File(snap.path + "-wal").delete()
            File(snap.path + "-shm").delete()
            File(snap.path + "-journal").delete()
            snapDir.delete()
        }
    }

    private fun walLooksValid(original: File): Boolean {
        val wal = File(original.path + "-wal")
        if (!wal.isFile || wal.length() == 0L) return true
        if (wal.length() < 32L) return false
        val magic = ByteArray(4)
        wal.inputStream().use { input ->
            if (input.read(magic) != 4) return false
        }
        val value = ((magic[0].toInt() and 0xff) shl 24) or
            ((magic[1].toInt() and 0xff) shl 16) or
            ((magic[2].toInt() and 0xff) shl 8) or
            (magic[3].toInt() and 0xff)
        return value == 0x377f0682.toInt() || value == 0x377f0683.toInt()
    }

    private fun copySibling(original: File, snap: File, suffix: String) {
        val source = File(original.path + suffix)
        val target = File(snap.path + suffix)
        if (source.isFile) {
            source.copyTo(target, overwrite = true)
        } else if (target.exists()) {
            target.delete()
        }
    }
}
