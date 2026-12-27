package com.iips.launcher.telemetry.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TelemetryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TelemetryEntity)

    @Query("SELECT * FROM pending_telemetry ORDER BY id ASC LIMIT 50")
    suspend fun getPendingBatch(): List<TelemetryEntity>

    @Query("SELECT COUNT(*) FROM pending_telemetry")
    suspend fun countPending(): Int

    @Query("SELECT MIN(timestamp) FROM pending_telemetry")
    suspend fun oldestTimestamp(): Long?

    @Query(
        "DELETE FROM pending_telemetry WHERE id IN (" +
            "SELECT id FROM pending_telemetry ORDER BY id ASC LIMIT :limit)",
    )
    suspend fun deleteOldest(limit: Int): Int

    @Query("DELETE FROM pending_telemetry WHERE timestamp < :cutoffMs")
    suspend fun deleteOlderThan(cutoffMs: Long): Int

    @Query("DELETE FROM pending_telemetry WHERE id IN (:ids)")
    suspend fun deleteBatch(ids: List<Long>)
}
