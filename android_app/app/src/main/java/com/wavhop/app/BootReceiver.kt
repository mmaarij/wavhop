package com.wavhop.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.wavhop.app.data.PairedPcRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON"
        ) {
            try {
                val profiles = PairedPcRepository.getProfiles(context)
                if (profiles.any { it.isEnabled }) {
                    Log.i("BootReceiver", "System event ($action) received with enabled PCs. Starting MediaBridgeService...")
                    val serviceIntent = Intent(context, MediaBridgeService::class.java)
                    ContextCompat.startForegroundService(context, serviceIntent)
                }
            } catch (e: Exception) {
                Log.e("BootReceiver", "Failed to start MediaBridgeService on boot", e)
            }
        }
    }
}
