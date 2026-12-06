package com.wavhop.app.ui

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.wavhop.app.BuildConfig
import com.wavhop.app.MediaBridgeService
import com.wavhop.app.data.AndroidAvailableUpdate
import com.wavhop.app.data.AndroidUpdateChecker
import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.data.PairedPcProfile
import com.wavhop.app.data.PairedPcRepository
import com.wavhop.app.service.KeepAliveWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

sealed class RelayHealthStatus {
    data object Checking : RelayHealthStatus()
    data class Online(val latencyMs: Long) : RelayHealthStatus()
    data object Offline : RelayHealthStatus()
}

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

    private val _relayHealth = MutableStateFlow<RelayHealthStatus>(RelayHealthStatus.Checking)
    val relayHealth: StateFlow<RelayHealthStatus> = _relayHealth.asStateFlow()

    @Volatile
    private var isCheckingRelayHealth = false

    init {
        PairedPcRepository.ensureInitialized(application)
        if (BuildConfig.ENABLE_SELF_UPDATER) {
            checkForUpdates(silent = true)
        }
    }

    val pairedProfiles: StateFlow<List<PairedPcProfile>> = PairedPcRepository.profilesFlow
    val liveStates: StateFlow<Map<String, DecryptedPcMediaState>> = PairedPcRepository.liveStatesFlow
    val activeDeviceId: StateFlow<String?> = PairedPcRepository.activeDeviceIdFlow
    val mqttConnected: StateFlow<Boolean> = PairedPcRepository.mqttConnectedFlow

    fun checkRelayHealth() {
        if (isCheckingRelayHealth) return
        isCheckingRelayHealth = true
        _relayHealth.value = RelayHealthStatus.Checking

        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                var conn: HttpURLConnection? = null
                try {
                    val healthUrl = resolveHealthUrl()
                    val startNs = System.nanoTime()
                    conn = (URL(healthUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 5_000
                        readTimeout = 5_000
                        useCaches = false
                    }
                    val code = conn.responseCode
                    val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                    if (code in 200..299) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        val status = JSONObject(body).optString("status", "")
                        if (status.equals("ok", ignoreCase = true)) {
                            RelayHealthStatus.Online(latencyMs)
                        } else {
                            RelayHealthStatus.Offline
                        }
                    } else {
                        RelayHealthStatus.Offline
                    }
                } catch (_: Exception) {
                    RelayHealthStatus.Offline
                } finally {
                    conn?.disconnect()
                }
            }
            _relayHealth.value = result
            isCheckingRelayHealth = false
        }
    }

    private fun resolveHealthUrl(): String {
        val broker = pairedProfiles.value.firstOrNull()?.brokerUrl
        if (!broker.isNullOrBlank()) {
            try {
                val host = URI(broker.trim()).host
                if (!host.isNullOrBlank()) {
                    return "https://$host/health"
                }
            } catch (_: Exception) {
            }
        }
        return "https://relay.wavhop.tech/health"
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (!BuildConfig.ENABLE_SELF_UPDATER) return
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
        val ctx = getApplication<Application>()
        val isProfileEnabled = pairedProfiles.value.any { it.deviceId == deviceId && it.isEnabled }
        if (MediaBridgeService.isServiceRunning && isProfileEnabled) {
            try {
                val intent = Intent(ctx, MediaBridgeService::class.java).apply {
                    action = MediaBridgeService.ACTION_UNPAIR_PC
                    putExtra(MediaBridgeService.EXTRA_DEVICE_ID, deviceId)
                }
                ContextCompat.startForegroundService(ctx, intent)
                return
            } catch (_: Exception) {
            }
        }
        PairedPcRepository.deleteProfile(ctx, deviceId)
        notifyServiceToRefresh()
    }

    fun notifyServiceToRefresh() {
        val ctx = getApplication<Application>()
        if (!PairedPcRepository.hasEnabledProfiles(ctx)) {
            KeepAliveWorker.cancel(ctx)
            // If MediaBridgeService is currently running, its profilesFlow collector
            // will immediately disconnect MQTT, release wake locks, and call stopSelf().
            return
        }

        try {
            KeepAliveWorker.schedule(ctx)
            val intent = Intent(ctx, MediaBridgeService::class.java).apply {
                action = MediaBridgeService.ACTION_REFRESH_PROFILES
            }
            ContextCompat.startForegroundService(ctx, intent)
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Could not notify MediaBridgeService", e)
        }
    }
}
