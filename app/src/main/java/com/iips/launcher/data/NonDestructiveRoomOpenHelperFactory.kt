package com.iips.launcher.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory

/**
 * Room open-helper factory that refuses data-loss recovery. Corruption callbacks
 * preserve the operational file; allowDataLossOnRecovery is forced off so the
 * helper cannot delete and recreate the database.
 */
class NonDestructiveRoomOpenHelperFactory : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val preserving = object : SupportSQLiteOpenHelper.Callback(configuration.callback.version) {
            override fun onConfigure(db: SupportSQLiteDatabase) = configuration.callback.onConfigure(db)
            override fun onCreate(db: SupportSQLiteDatabase) = configuration.callback.onCreate(db)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                configuration.callback.onUpgrade(db, oldVersion, newVersion)
            override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                configuration.callback.onDowngrade(db, oldVersion, newVersion)
            override fun onOpen(db: SupportSQLiteDatabase) = configuration.callback.onOpen(db)
            override fun onCorruption(db: SupportSQLiteDatabase) {
                android.util.Log.e("PdsPersistence", "sqlite corruption preserved path=${db.path}")
            }
        }
        val safe = SupportSQLiteOpenHelper.Configuration(
            configuration.context,
            configuration.name,
            preserving,
            configuration.useNoBackupDirectory,
            false,
        )
        return FrameworkSQLiteOpenHelperFactory().create(safe)
    }
}
