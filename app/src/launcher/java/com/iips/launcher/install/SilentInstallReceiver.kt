package com.iips.launcher.install

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.iips.launcher.workers.InstallReportingWorker
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Receiver that handles completion broadcasts from the PackageInstaller.
 */
@AndroidEntryPoint
class SilentInstallReceiver : BroadcastReceiver() {

    @Inject
    lateinit var rollbackManager: InstallRollbackManager

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == SilentInstallEngine.ACTION_INSTALL_COMPLETE) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val packageName = intent.getStringExtra("package_name") ?: "unknown"
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirmation = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirmation != null) {
                        confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(confirmation)
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    Log.i("SilentInstallReceiver", "Successfully installed \$packageName")
                    intent.getStringExtra("manifest_id")?.let { manifestId ->
                        val signers = intent.getStringArrayExtra("signer_sha256") ?: emptyArray()
                        val receipt = Data.Builder()
                            .putString("manifest_id", manifestId)
                            .putLong("manifest_version", intent.getLongExtra("manifest_version", 0))
                            .putString("device_id", intent.getStringExtra("device_id"))
                            .putString("tenant_id", intent.getStringExtra("tenant_id"))
                            .putString("package_name", packageName)
                            .putString("apk_sha256", intent.getStringExtra("apk_sha256"))
                            .putStringArray("signer_sha256", signers)
                            .build()
                        WorkManager.getInstance(context).enqueueUniqueWork(
                            "pds-install-$manifestId-$packageName",
                            ExistingWorkPolicy.KEEP,
                            OneTimeWorkRequestBuilder<InstallReportingWorker>().setInputData(receipt).build(),
                        )
                    }
                    rollbackManager.handleSuccess(packageName)
                }
                else -> {
                    Log.e("SilentInstallReceiver", "Failed to install \$packageName: \$message")
                    rollbackManager.handleFailure(packageName, status, message)
                }
            }
        }
    }
}
