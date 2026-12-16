package com.wavhop.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.UserManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.wavhop.app.data.PairedPcRepository
import com.wavhop.app.service.KeepAliveWorker
import com.wavhop.app.service.UpdateCheckWorker

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_USER_UNLOCKED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && userManager?.isUserUnlocked == false) {
                // Credential-encrypted storage (EncryptedSharedPreferences) becomes readable on USER_UNLOCKED / BOOT_COMPLETED
                Log.i("BootReceiver", "Received $action before user unlock; waiting for USER_UNLOCKED.")
                return
            }

            try {
                UpdateCheckWorker.scheduleDaily(context)
                val profiles = PairedPcRepository.getProfiles(context)
                if (profiles.any { it.isEnabled }) {
                    Log.i("BootReceiver", "System event ($action) received with enabled PCs. Starting MediaBridgeService...")
                    KeepAliveWorker.schedule(context)
                    val serviceIntent = Intent(context, MediaBridgeService::class.java)
                    ContextCompat.startForegroundService(context, serviceIntent)
                } else {
                    KeepAliveWorker.cancel(context)
                }
            } catch (e: Exception) {
                Log.e("BootReceiver", "Failed to start MediaBridgeService on $action", e)
            }
        }
    }
}
