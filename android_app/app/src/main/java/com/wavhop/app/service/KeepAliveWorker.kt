package com.wavhop.app.service

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.wavhop.app.MediaBridgeService
import com.wavhop.app.data.PairedPcRepository
import java.util.concurrent.TimeUnit

/**
 * Periodic WorkManager watchdog (runs every 15 minutes) that guarantees
 * MediaBridgeService restarts automatically if the OS or an aggressive OEM battery killer
 * ever terminates it in the background.
 */
class KeepAliveWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : Worker(appContext, workerParams) {

    companion object {
        private const val TAG = "KeepAliveWorker"
        private const val UNIQUE_WORK_NAME = "wavhop_service_keepalive_watchdog"

        fun schedule(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val request = PeriodicWorkRequestBuilder<KeepAliveWorker>(
                    15, TimeUnit.MINUTES
                )
                    .setConstraints(constraints)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    UNIQUE_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not schedule KeepAliveWorker", e)
            }
        }

        fun cancel(context: Context) {
            try {
                WorkManager.getInstance(context.applicationContext)
                    .cancelUniqueWork(UNIQUE_WORK_NAME)
            } catch (e: Exception) {
                Log.w(TAG, "Could not cancel KeepAliveWorker", e)
            }
        }
    }

    override fun doWork(): Result {
        try {
            val userManager = applicationContext.getSystemService(Context.USER_SERVICE) as? UserManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && userManager?.isUserUnlocked == false) {
                return Result.retry()
            }

            val enabledProfiles = PairedPcRepository.getProfiles(applicationContext).filter { it.isEnabled }
            if (enabledProfiles.isEmpty()) {
                cancel(applicationContext)
                return Result.success()
            }

            if (!MediaBridgeService.isServiceRunning) {
                Log.i(TAG, "Watchdog detected MediaBridgeService stopped. Restarting foreground service...")
                val serviceIntent = Intent(applicationContext, MediaBridgeService::class.java)
                ContextCompat.startForegroundService(applicationContext, serviceIntent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Watchdog could not restart MediaBridgeService: ${e.message}")
        }
        return Result.success()
    }
}
