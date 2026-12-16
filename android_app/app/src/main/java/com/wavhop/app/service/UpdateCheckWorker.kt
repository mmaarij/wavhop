package com.wavhop.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.install.model.UpdateAvailability
import com.wavhop.app.BuildConfig
import com.wavhop.app.MainActivity
import com.wavhop.app.R
import com.wavhop.app.data.AndroidUpdateChecker
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Lightweight background update checker that polls GitHub Releases (for GitHub APK builds)
 * or Google Play (for Play Store builds) once every 24 hours and on app startup,
 * posting a single notification per new version.
 */
class UpdateCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "UpdateCheckWorker"
        private const val PERIODIC_WORK_NAME = "wavhop_daily_update_check"
        private const val IMMEDIATE_WORK_NAME = "wavhop_startup_update_check"
        private const val PREFS_NAME = "wavhop_update_notifications"
        private const val KEY_LAST_NOTIFIED = "last_notified_update_key"
        const val UPDATES_CHANNEL_ID = "wavhop_app_updates_channel"
        private const val UPDATE_NOTIFICATION_ID = 1003

        fun ensureUpdateChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val channel = NotificationChannel(
                    UPDATES_CHANNEL_ID,
                    "wavhop App Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifies you when a new version of wavhop is available"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }

        fun scheduleDaily(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
                    24, TimeUnit.HOURS
                )
                    .setConstraints(constraints)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not schedule daily update check", e)
            }
        }

        fun checkNow(context: Context) {
            try {
                val constraints = Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()

                val request = OneTimeWorkRequestBuilder<UpdateCheckWorker>()
                    .setConstraints(constraints)
                    .build()

                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    IMMEDIATE_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    request
                )
            } catch (e: Exception) {
                Log.w(TAG, "Could not enqueue startup update check", e)
            }
        }
    }

    override suspend fun doWork(): Result {
        try {
            if (BuildConfig.ENABLE_SELF_UPDATER) {
                checkGithubReleaseAndNotify()
            } else {
                checkPlayStoreAndNotify()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Update check failed: ${e.message}")
        }
        return Result.success()
    }

    private suspend fun checkGithubReleaseAndNotify() {
        val currentVersionName = try {
            val pInfo = applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
            pInfo.versionName?.ifBlank { "1.0.0" } ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }

        val found = AndroidUpdateChecker.checkForUpdate(currentVersionName) ?: return
        val noticeKey = "github:${found.tagName}"
        if (!shouldNotify(noticeKey)) return

        val openAppIntent = Intent(applicationContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            UPDATE_NOTIFICATION_ID,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (postUpdateNotification(
                title = "wavhop ${found.tagName} available",
                body = "A new version of wavhop is ready on GitHub. Tap to open and download.",
                contentIntent = pendingIntent
            )
        ) {
            markNotified(noticeKey)
        }
    }

    private suspend fun checkPlayStoreAndNotify() {
        val info = queryPlayUpdateInfo() ?: return
        if (info.updateAvailability() != UpdateAvailability.UPDATE_AVAILABLE) return

        val noticeKey = "play:${info.availableVersionCode()}"
        if (!shouldNotify(noticeKey)) return

        val playIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=${applicationContext.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            UPDATE_NOTIFICATION_ID,
            playIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        if (postUpdateNotification(
                title = "wavhop update available",
                body = "A new version of wavhop is ready on Google Play. Tap to update.",
                contentIntent = pendingIntent
            )
        ) {
            markNotified(noticeKey)
        }
    }

    private suspend fun queryPlayUpdateInfo(): AppUpdateInfo? {
        return withTimeoutOrNull(15_000L) {
            suspendCancellableCoroutine { cont ->
                try {
                    val manager = AppUpdateManagerFactory.create(applicationContext)
                    manager.appUpdateInfo
                        .addOnSuccessListener { info ->
                            if (cont.isActive) cont.resume(info)
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(null)
                        }
                        .addOnCanceledListener {
                            if (cont.isActive) cont.resume(null)
                        }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    private fun shouldNotify(noticeKey: String): Boolean {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val previous = prefs.getString(KEY_LAST_NOTIFIED, null)
        return !noticeKey.equals(previous, ignoreCase = true)
    }

    private fun markNotified(noticeKey: String) {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_LAST_NOTIFIED, noticeKey).apply()
    }

    private fun postUpdateNotification(
        title: String,
        body: String,
        contentIntent: PendingIntent
    ): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }

        ensureUpdateChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, UPDATES_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_laptop)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(UPDATE_NOTIFICATION_ID, notification)
        return true
    }
}
