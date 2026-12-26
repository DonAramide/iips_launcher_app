package com.iips.launcher.data

import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.util.Log

/**
 * Corruption handler that preserves the operational database bytes.
 * DefaultDatabaseErrorHandler deletes the file; this handler does not.
 */
class NonDestructiveDatabaseErrorHandler : DatabaseErrorHandler {
    override fun onCorruption(dbObj: SQLiteDatabase) {
        Log.e(TAG, "sqlite corruption preserved path=${dbObj.path}")
    }

    companion object {
        private const val TAG = "PdsPersistence"
    }
}
