package com.iips.launcher.aai.store

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [AaiEventEntity::class], version = 1, exportSchema = false)
abstract class AaiDatabase : RoomDatabase() {
    abstract fun aaiEventDao(): AaiEventDao

    companion object {
        @Volatile
        private var INSTANCE: AaiDatabase? = null

        fun getDatabase(context: android.content.Context): AaiDatabase {
            return INSTANCE ?: synchronized(this) {
                val decision = com.iips.launcher.data.PersistenceDatabaseInspector.inspect(
                    context.applicationContext,
                    "aai_database",
                    expectedVersion = 1,
                    supportedFromVersions = emptySet(),
                )
                com.iips.launcher.data.PersistenceDatabaseInspector.requireOpenAllowed(decision, "aai_database")
                val instance = androidx.room.Room.databaseBuilder(
                    context.applicationContext,
                    AaiDatabase::class.java,
                    "aai_database"
                )
                .openHelperFactory(com.iips.launcher.data.NonDestructiveRoomOpenHelperFactory())
                .build()
                try {
                    instance.openHelper.writableDatabase
                } catch (error: Exception) {
                    runCatching { instance.close() }
                    throw com.iips.launcher.data.PersistenceBlockedException(
                        com.iips.launcher.data.PersistenceOpenPolicy.DIAG_CORRUPT,
                        "aai_database",
                    )
                }
                com.iips.launcher.data.SqliteHeaderInspector.markInitialized(
                    context.applicationContext.getDatabasePath("aai_database"),
                )
                INSTANCE = instance
                instance
            }
        }
    }
}
