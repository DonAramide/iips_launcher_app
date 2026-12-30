package com.iips.launcher.guard.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.iips.launcher.guard.data.GuardEventDao
import com.iips.launcher.guard.data.LocationReportDao
import com.iips.launcher.network.ConfigService
import com.iips.launcher.network.models.MdmEventRequest
import com.iips.launcher.storage.SecurePreferences
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Guard location / event sync.
 * Gate F: must NOT smuggle recovery GPS through routine fleet heartbeat/batch.
 * Location reports use POST /device/event with type LOCATION_REPORT.
 */
@HiltWorker
class LocationSyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val guardEventDao: GuardEventDao,
    private val locationReportDao: LocationReportDao,
    private val configService: ConfigService,
) : CoroutineWorker(context, workerParams) {

    companion object {
        private const val TAG = "LocationSyncWorker"
        private const val WORK_NAME = "com.iips.launcher.guard.work.LOCATION_SYNC"
        private const val LOCATION_BATCH_SIZE = 20
        const val MAX_RETAINED_LOCATIONS = 200

        fun schedule(context: Context) {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                .build()

            val request = androidx.work.PeriodicWorkRequestBuilder<LocationSyncWorker>(
                15, java.util.concurrent.TimeUnit.MINUTES
            )
                .setConstraints(constraints)
                .setBackoffCriteria(
                    androidx.work.BackoffPolicy.EXPONENTIAL,
                    30,
                    java.util.concurrent.TimeUnit.SECONDS
                )
                .build()

            androidx.work.WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                androidx.work.ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun startImmediateSync(context: Context) {
            val constraints = androidx.work.Constraints.Builder()
                .setRequiredNetworkType(androidx.work.NetworkType.CONNECTED)
                .build()

            val request = androidx.work.OneTimeWorkRequestBuilder<LocationSyncWorker>()
                .setConstraints(constraints)
                .build()

            androidx.work.WorkManager.getInstance(context).enqueue(request)
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        Log.d(TAG, "LocationSyncWorker sync loop executing...")

        if (!SecurePreferences.isRegistered(context)) {
            Log.w(TAG, "Device not registered, skipping Guard sync")
            return Result.success()
        }

        val token = SecurePreferences.getDeviceToken(context) ?: return Result.success()

        try {
            val unsyncedEvents = guardEventDao.getUnsyncedEvents()
            if (unsyncedEvents.isNotEmpty()) {
                Log.d(TAG, "Syncing ${unsyncedEvents.size} unsynced security events")
                for (event in unsyncedEvents) {
                    val payload = mutableMapOf<String, Any>(
                        "event_id" to event.id,
                        "timestamp" to event.timestamp
                    )
                    event.payloadJson?.let {
                        payload["details"] = it
                    }

                    val request = MdmEventRequest(type = event.eventType, payload = payload)
                    val response = configService.sendEvent("Bearer $token", request)
                    if (response.isSuccessful) {
                        guardEventDao.markEventsSynced(listOf(event.id))
                    } else {
                        Log.e(TAG, "Failed to upload event ${event.id}: code=${response.code()}")
                    }
                }
                guardEventDao.pruneSyncedEvents()
            }

            locationReportDao.pruneSyncedLocations()
            locationReportDao.retainLatestLocations(MAX_RETAINED_LOCATIONS)
            val unsyncedLocations = locationReportDao.getUnsyncedLocations(LOCATION_BATCH_SIZE)
            if (unsyncedLocations.isNotEmpty()) {
                Log.d(TAG, "Syncing ${unsyncedLocations.size} Guard location reports via device/event")
                for (report in unsyncedLocations) {
                    val payload = mutableMapOf<String, Any>(
                        "lat" to report.latitude,
                        "lng" to report.longitude,
                        "recorded_at" to report.timestamp,
                        "purpose" to "guard_recovery",
                    )
                    com.iips.launcher.core.HardwareProvider.getCurrentIpAddress(applicationContext)?.let {
                        payload["ip_address"] = it
                    }
                    val request = MdmEventRequest(type = "LOCATION_REPORT", payload = payload)
                    val response = configService.sendEvent("Bearer $token", request)
                    if (response.isSuccessful) {
                        locationReportDao.markLocationsSynced(listOf(report.id))
                    } else {
                        Log.e(TAG, "Failed to upload location ${report.id}: code=${response.code()}")
                        locationReportDao.pruneSyncedLocations()
                        return Result.retry()
                    }
                }
                locationReportDao.pruneSyncedLocations()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in LocationSyncWorker", e)
            return Result.retry()
        }

        return Result.success()
    }
}
