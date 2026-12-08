package com.wavhop.app.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.core.content.ContextCompat
import com.wavhop.app.MainActivity
import com.wavhop.app.MediaBridgeService
import com.wavhop.app.R
import com.wavhop.app.data.PairedPcRepository

/**
 * Native Android Quick Settings tile allowing users to toggle wavhop's background
 * relay ON (restoring previously enabled PCs) or OFF (deep sleep, zero wake locks)
 * in a single tap from the notification shade.
 */
class WavhopTileService : TileService() {

    companion object {
        private const val TAG = "WavhopTileService"

        fun requestTileUpdate(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, WavhopTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        val appContext = applicationContext
        val profiles = PairedPcRepository.getProfiles(appContext)

        if (profiles.isEmpty()) {
            openDashboard()
            return
        }

        val hasEnabled = profiles.any { it.isEnabled }
        if (hasEnabled) {
            Log.i(TAG, "Quick Settings tile tapped while active - disabling all PCs and sleeping.")
            PairedPcRepository.disableAllProfiles(appContext)
            KeepAliveWorker.cancel(appContext)
            if (MediaBridgeService.isServiceRunning) {
                try {
                    val stopIntent = Intent(appContext, MediaBridgeService::class.java)
                        .setAction(MediaBridgeService.ACTION_DISABLE_ALL_AND_STOP)
                    appContext.startService(stopIntent)
                } catch (_: Exception) {
                }
            }
        } else {
            Log.i(TAG, "Quick Settings tile tapped while sleeping - restoring enabled PCs.")
            val restoredCount = PairedPcRepository.restoreEnabledProfiles(appContext)
            if (restoredCount > 0) {
                KeepAliveWorker.schedule(appContext)
                try {
                    val startIntent = Intent(appContext, MediaBridgeService::class.java)
                        .setAction(MediaBridgeService.ACTION_REFRESH_PROFILES)
                    ContextCompat.startForegroundService(appContext, startIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "Could not start MediaBridgeService from Quick Settings tile", e)
                }
            }
        }

        refreshTileState()
    }

    private fun refreshTileState() {
        val tile = qsTile ?: return
        val profiles = PairedPcRepository.getProfiles(applicationContext)
        val enabledProfiles = profiles.filter { it.isEnabled }

        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_wavhop)
        tile.label = "wavhop"

        when {
            profiles.isEmpty() -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "No PCs paired"
                }
            }
            enabledProfiles.isEmpty() -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Sleeping"
                }
            }
            else -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (enabledProfiles.size == 1) {
                        enabledProfiles.first().deviceName
                    } else {
                        "${enabledProfiles.size} PCs active"
                    }
                }
            }
        }

        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openDashboard() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    30,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not launch MainActivity from Quick Settings tile", e)
        }
    }
}
