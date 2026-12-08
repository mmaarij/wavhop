package com.wavhop.app.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.wavhop.app.service.WavhopTileService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import java.util.UUID

object PairedPcRepository {
    private const val PREFS_FILE_NAME = "wavhop_paired_pcs_encrypted_prefs"
    private const val KEY_PROFILES_JSON_ARRAY = "paired_profiles_v1"
    private const val KEY_ANDROID_CLIENT_ID = "android_client_id_v1"
    private const val KEY_LAST_ENABLED_IDS = "last_enabled_device_ids_v1"

    private val _profilesFlow = MutableStateFlow<List<PairedPcProfile>>(emptyList())
    val profilesFlow: StateFlow<List<PairedPcProfile>> = _profilesFlow.asStateFlow()

    private val _liveStatesFlow = MutableStateFlow<Map<String, DecryptedPcMediaState>>(emptyMap())
    val liveStatesFlow: StateFlow<Map<String, DecryptedPcMediaState>> = _liveStatesFlow.asStateFlow()

    private val _activeDeviceIdFlow = MutableStateFlow<String?>(null)
    val activeDeviceIdFlow: StateFlow<String?> = _activeDeviceIdFlow.asStateFlow()

    private val _mqttConnectedFlow = MutableStateFlow(false)
    val mqttConnectedFlow: StateFlow<Boolean> = _mqttConnectedFlow.asStateFlow()

    @Volatile
    private var initialized = false
    private lateinit var prefs: SharedPreferences

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        prefs = try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                PREFS_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            appContext.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)
        }
        _profilesFlow.value = readProfilesFromPrefs()
        initialized = true
    }

    fun getProfiles(context: Context): List<PairedPcProfile> {
        ensureInitialized(context)
        return _profilesFlow.value
    }

    fun hasEnabledProfiles(context: Context): Boolean {
        return getProfiles(context).any { it.isEnabled }
    }

    @Synchronized
    fun getOrCreateClientId(context: Context): String {
        ensureInitialized(context)
        val existing = prefs.getString(KEY_ANDROID_CLIENT_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "and_${UUID.randomUUID().toString().replace("-", "").take(10)}"
        prefs.edit().putString(KEY_ANDROID_CLIENT_ID, generated).apply()
        return generated
    }

    fun getFriendlyDeviceName(context: Context): String {
        val customName = try {
            Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.trim()
        } catch (_: Exception) {
            null
        }
        if (!customName.isNullOrBlank()) return customName

        val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
        val model = Build.MODEL?.trim().orEmpty()
        return when {
            model.isBlank() -> "Android Device"
            manufacturer.isNotBlank() && !model.startsWith(manufacturer, ignoreCase = true) ->
                "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
            else -> model
        }
    }

    @Synchronized
    fun upsertProfileFromQr(context: Context, qrRawJson: String): PairedPcProfile {
        ensureInitialized(context)
        val parsed = PairedPcProfile.fromQrOrStorageJson(qrRawJson)
        val current = _profilesFlow.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.deviceId == parsed.deviceId }
        if (existingIdx >= 0) {
            current[existingIdx] = parsed
        } else {
            current.add(parsed)
        }
        saveProfilesToPrefs(current)
        _profilesFlow.value = current
        WavhopTileService.requestTileUpdate(context)
        return parsed
    }

    @Synchronized
    fun setProfileEnabled(context: Context, deviceId: String, enabled: Boolean) {
        ensureInitialized(context)
        val updated = _profilesFlow.value.map {
            if (it.deviceId == deviceId) it.copy(isEnabled = enabled) else it
        }
        saveProfilesToPrefs(updated)
        _profilesFlow.value = updated
        if (!enabled) {
            removeLiveState(deviceId)
        }
        WavhopTileService.requestTileUpdate(context)
    }

    @Synchronized
    fun disableAllProfiles(context: Context) {
        ensureInitialized(context)
        val currentlyEnabledIds = _profilesFlow.value.filter { it.isEnabled }.map { it.deviceId }
        if (currentlyEnabledIds.isNotEmpty()) {
            saveLastEnabledIds(currentlyEnabledIds)
        }
        val updated = _profilesFlow.value.map { it.copy(isEnabled = false) }
        saveProfilesToPrefs(updated)
        _profilesFlow.value = updated
        _liveStatesFlow.value = emptyMap()
        _activeDeviceIdFlow.value = null
        _mqttConnectedFlow.value = false
        WavhopTileService.requestTileUpdate(context)
    }

    @Synchronized
    fun restoreEnabledProfiles(context: Context): Int {
        ensureInitialized(context)
        val current = _profilesFlow.value
        if (current.isEmpty()) return 0

        val savedIds = readLastEnabledIds()
        val existingIds = current.map { it.deviceId }.toSet()
        val targetIds = savedIds.intersect(existingIds).ifEmpty { existingIds }

        val updated = current.map { profile ->
            profile.copy(isEnabled = profile.deviceId in targetIds)
        }
        saveProfilesToPrefs(updated)
        _profilesFlow.value = updated
        WavhopTileService.requestTileUpdate(context)
        return updated.count { it.isEnabled }
    }

    @Synchronized
    fun deleteProfile(context: Context, deviceId: String) {
        ensureInitialized(context)
        val updated = _profilesFlow.value.filterNot { it.deviceId == deviceId }
        saveProfilesToPrefs(updated)
        _profilesFlow.value = updated
        removeLiveState(deviceId)
        WavhopTileService.requestTileUpdate(context)
    }

    fun updateLiveState(state: DecryptedPcMediaState, activeDeviceId: String?) {
        val mutable = _liveStatesFlow.value.toMutableMap()
        mutable[state.deviceId] = state
        _liveStatesFlow.value = mutable
        _activeDeviceIdFlow.value = activeDeviceId
    }

    fun removeLiveState(deviceId: String) {
        val mutable = _liveStatesFlow.value.toMutableMap()
        mutable.remove(deviceId)
        _liveStatesFlow.value = mutable
        if (_activeDeviceIdFlow.value == deviceId) {
            _activeDeviceIdFlow.value = null
        }
    }

    fun setActiveDeviceId(activeDeviceId: String?) {
        _activeDeviceIdFlow.value = activeDeviceId
    }

    fun setMqttConnected(connected: Boolean) {
        _mqttConnectedFlow.value = connected
    }

    private fun readProfilesFromPrefs(): List<PairedPcProfile> {
        val raw = prefs.getString(KEY_PROFILES_JSON_ARRAY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<PairedPcProfile>()
            for (i in 0 until arr.length()) {
                val itemStr = arr.getJSONObject(i).toString()
                list.add(PairedPcProfile.fromQrOrStorageJson(itemStr))
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveProfilesToPrefs(profiles: List<PairedPcProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PROFILES_JSON_ARRAY, arr.toString()).apply()
    }

    private fun saveLastEnabledIds(ids: List<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        prefs.edit().putString(KEY_LAST_ENABLED_IDS, arr.toString()).apply()
    }

    private fun readLastEnabledIds(): Set<String> {
        val raw = prefs.getString(KEY_LAST_ENABLED_IDS, null) ?: return emptySet()
        return try {
            val arr = JSONArray(raw)
            val result = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val id = arr.optString(i, "").trim()
                if (id.isNotEmpty()) result.add(id)
            }
            result
        } catch (_: Exception) {
            emptySet()
        }
    }
}
