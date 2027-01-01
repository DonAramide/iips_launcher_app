package com.iips.launcher.data

import java.io.File
import java.io.RandomAccessFile

/**
 * Non-destructive SQLite header inspection. Does not open the operational
 * database and does not invoke Android corruption handlers.
 */
object SqliteHeaderInspector {
    private val MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    data class Header(
        val valid: Boolean,
        val userVersion: Int?,
        val pageSize: Int?,
    )

    fun inspect(file: File): Header {
        if (!file.isFile || file.length() < 100L) {
            return Header(false, null, null)
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val header = ByteArray(100)
                if (raf.read(header) != 100) {
                    return Header(false, null, null)
                }
                if (!header.copyOfRange(0, 16).contentEquals(MAGIC)) {
                    return Header(false, null, null)
                }
                val pageSizeRaw = ((header[16].toInt() and 0xff) shl 8) or (header[17].toInt() and 0xff)
                val pageSize = if (pageSizeRaw == 1) 65536 else pageSizeRaw
                if (pageSize < 512 || (pageSize and (pageSize - 1)) != 0) {
                    return Header(false, null, null)
                }
                val userVersion = ((header[60].toInt() and 0xff) shl 24) or
                    ((header[61].toInt() and 0xff) shl 16) or
                    ((header[62].toInt() and 0xff) shl 8) or
                    (header[63].toInt() and 0xff)
                Header(true, userVersion, pageSize)
            }
        } catch (_: Exception) {
            Header(false, null, null)
        }
    }

    fun markerFile(databaseFile: File): File = File(databaseFile.path + ".initialized")

    fun previouslyInitialized(databaseFile: File): Boolean = markerFile(databaseFile).isFile

    fun markInitialized(databaseFile: File) {
        val marker = markerFile(databaseFile)
        marker.parentFile?.mkdirs()
        if (!marker.exists()) {
            marker.writeText("initialized\n")
        }
    }

    fun clearInitialized(databaseFile: File) {
        markerFile(databaseFile).delete()
    }
}
