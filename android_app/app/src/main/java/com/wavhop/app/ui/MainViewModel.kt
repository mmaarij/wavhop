package com.wavhop.app.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wavhop.app.MediaBridgeService
import com.wavhop.app.data.AndroidAvailableUpdate
import com.wavhop.app.data.AndroidUpdateChecker
import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.data.PairedPcProfile
import com.wavhop.app.data.PairedPcRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val currentVersionName: String = try {
        val pInfo = application.packageManager.getPackageInfo(application.packageName, 0)
        pInfo.versionName?.ifBlank { "1.0.0" } ?: "1.0.0"
    } catch (_: Exception) {
        "1.0.0"
    }

    private val _availableUpdate = MutableStateFlow<AndroidAvailableUpdate?>(null)
    val availableUpdate: StateFlow<AndroidAvailableUpdate?> = _availableUpdate.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _updateStatusMessage = MutableStateFlow<String?>(null)
    val updateStatusMessage: StateFlow<String?> = _updateStatusMessage.asStateFlow()

    init {
        PairedPcRepository.ensureInitialized(application)
        checkForUpdates(silent = true)
    }

    val pairedProfiles: StateFlow<List<PairedPcProfile>> = PairedPcRepository.profilesFlow
    val liveStates: StateFlow<Map<String, DecryptedPcMediaState>> = PairedPcRepository.liveStatesFlow
    val activeDeviceId: StateFlow<String?> = PairedPcRepository.activeDeviceIdFlow
    val mqttConnected: StateFlow<Boolean> = PairedPcRepository.mqttConnectedFlow

    fun checkForUpdates(silent: Boolean = false) {
        if (_isCheckingUpdate.value) return
        viewModelScope.launch {
            _isCheckingUpdate.value = true
            if (!silent) {
                _updateStatusMessage.value = "Checking GitHub Releases..."
            }
            val found = AndroidUpdateChecker.checkForUpdate(currentVersionName)
            _availableUpdate.value = found
            _updateStatusMessage.value = when {
                found != null -> "Update ${found.tagName} available"
                !silent -> "Up to date (v$currentVersionName)"
                else -> null
            }
            _isCheckingUpdate.value = false
        }
    }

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
        try {
            val ctx = getApplication<Application>()
            if (MediaBridgeService.isServiceRunning) {
                val intent = Intent(ctx, MediaBridgeService::class.java).apply {
                    action = MediaBridgeService.ACTION_UNPAIR_PC
                    putExtra(MediaBridgeService.EXTRA_DEVICE_ID, deviceId)
                }
                ContextCompat.startForegroundService(ctx, intent)
                return
            }
        } catch (_: Exception) {
        }
        val ctx = getApplication<Application>()
        PairedPcRepository.deleteProfile(ctx, deviceId)
        notifyServiceToRefresh()
    }

    fun notifyServiceToRefresh() {
        try {
            val ctx = getApplication<Application>()
            val intent = Intent(ctx, MediaBridgeService::class.java).apply {
                action = MediaBridgeService.ACTION_REFRESH_PROFILES
            }
            ContextCompat.startForegroundService(ctx, intent)
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Could not notify MediaBridgeService", e)
        }
    }
}
