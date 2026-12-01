package com.wavhop.app.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import com.wavhop.app.MediaBridgeService
import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.data.PairedPcProfile
import com.wavhop.app.data.PairedPcRepository
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {

    init {
        PairedPcRepository.ensureInitialized(application)
    }

    val pairedProfiles: StateFlow<List<PairedPcProfile>> = PairedPcRepository.profilesFlow
    val liveStates: StateFlow<Map<String, DecryptedPcMediaState>> = PairedPcRepository.liveStatesFlow
    val activeDeviceId: StateFlow<String?> = PairedPcRepository.activeDeviceIdFlow
    val mqttConnected: StateFlow<Boolean> = PairedPcRepository.mqttConnectedFlow

    fun importQrCodeJson(rawQrJson: String): Result<PairedPcProfile> {
        return try {
            val ctx = getApplication<Application>()
            val profile = PairedPcRepository.upsertProfileFromQr(ctx, rawQrJson)
            notifyServiceToRefresh()
            Result.success(profile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun setPcEnabled(deviceId: String, enabled: Boolean) {
        val ctx = getApplication<Application>()
        PairedPcRepository.setProfileEnabled(ctx, deviceId, enabled)
        notifyServiceToRefresh()
    }

    fun unpairPc(deviceId: String) {
        val ctx = getApplication<Application>()
        PairedPcRepository.deleteProfile(ctx, deviceId)
        notifyServiceToRefresh()
    }

    fun notifyServiceToRefresh() {
        val ctx = getApplication<Application>()
        val intent = Intent(ctx, MediaBridgeService::class.java).apply {
            action = MediaBridgeService.ACTION_REFRESH_PROFILES
        }
        ContextCompat.startForegroundService(ctx, intent)
    }
}
