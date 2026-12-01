package com.wavhop.app.data

import android.graphics.Bitmap
import org.json.JSONObject
import java.util.Base64

data class PairedPcProfile(
    val userId: String,
    val deviceId: String,
    val deviceName: String,
    val brokerUrl: String,
    val username: String,
    val password: String,
    val aesKeyBase64: String,
    val isEnabled: Boolean = true,
    val pairedAtEpochMs: Long = System.currentTimeMillis()
) {
    val stateTopic: String
        get() = "media/users/$userId/devices/$deviceId/state"

    val wildcardStateTopic: String
        get() = "media/users/$userId/devices/+/state"

    val controlTopic: String
        get() = "media/users/$userId/devices/$deviceId/control"

    val pahoServerUri: String
        get() {
            val trimmed = brokerUrl.trim()
            return when {
                trimmed.startsWith("mqtts://", ignoreCase = true) ->
                    "ssl://" + trimmed.substring("mqtts://".length)
                trimmed.startsWith("mqtt://", ignoreCase = true) ->
                    "tcp://" + trimmed.substring("mqtt://".length)
                trimmed.startsWith("ssl://", ignoreCase = true) ||
                        trimmed.startsWith("tcp://", ignoreCase = true) -> trimmed
                else -> "ssl://$trimmed"
            }
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("v", 1)
        put("broker", brokerUrl)
        put("user_id", userId)
        put("device_id", deviceId)
        put("device_name", deviceName)
        put("username", username)
        put("password", password)
        put("aes_key", aesKeyBase64)
        put("is_enabled", isEnabled)
        put("paired_at_ms", pairedAtEpochMs)
    }

    companion object {
        fun fromQrOrStorageJson(rawJson: String): PairedPcProfile {
            val json = try {
                JSONObject(rawJson.trim())
            } catch (e: Exception) {
                throw IllegalArgumentException("Invalid QR code JSON format", e)
            }

            val version = json.optInt("v", -1)
            require(version == 1) { "Unsupported QR schema version: $version (expected v=1)" }

            val broker = json.optString("broker", "").trim()
            val userId = json.optString("user_id", "").trim()
            val deviceId = json.optString("device_id", "").trim()
            val deviceName = json.optString("device_name", "").trim()
            val username = json.optString("username", "").trim()
            val password = json.optString("password", "").trim()
            val aesKey = json.optString("aes_key", "").trim()

            require(broker.startsWith("mqtts://") || broker.startsWith("ssl://") || broker.startsWith("mqtt://")) {
                "Broker URL must start with mqtts://"
            }
            require(userId.startsWith("usr_") && userId.length >= 8) { "Invalid user_id in QR code" }
            require(deviceId.startsWith("dev_") && deviceId.length >= 8) { "Invalid device_id in QR code" }
            require(deviceName.isNotEmpty()) { "device_name cannot be empty" }
            require(username.isNotEmpty() && password.isNotEmpty()) { "MQTT credentials missing in QR code" }

            val decodedKey = try {
                Base64.getDecoder().decode(aesKey)
            } catch (e: Exception) {
                throw IllegalArgumentException("aes_key is not valid Base64", e)
            }
            require(decodedKey.size == 32) {
                "aes_key must decode to 32 bytes (256-bit), got ${decodedKey.size} bytes"
            }

            return PairedPcProfile(
                userId = userId,
                deviceId = deviceId,
                deviceName = deviceName,
                brokerUrl = broker,
                username = username,
                password = password,
                aesKeyBase64 = aesKey,
                isEnabled = json.optBoolean("is_enabled", true),
                pairedAtEpochMs = json.optLong("paired_at_ms", System.currentTimeMillis())
            )
        }
    }
}

data class DecryptedPcMediaState(
    val version: Int = 1,
    val deviceId: String,
    val timestampMs: Long,
    val deviceName: String,
    val sourceApp: String,
    val status: String,
    val title: String,
    val artist: String,
    val album: String,
    val positionMs: Long,
    val durationMs: Long,
    val volumePercent: Int,
    val isMuted: Boolean,
    val canSeek: Boolean,
    val canNext: Boolean,
    val canPrevious: Boolean,
    val artworkBase64: String? = null,
    val artworkBitmap: Bitmap? = null,
    val receivedElapsedRealtimeMs: Long = 0L
) {
    val isPlaying: Boolean
        get() = status.equals("playing", ignoreCase = true)

    val isPaused: Boolean
        get() = status.equals("paused", ignoreCase = true)

    val isStopped: Boolean
        get() = status.equals("stopped", ignoreCase = true) ||
                (!isPlaying && !isPaused)

    companion object {
        fun fromDecryptedJson(
            deviceId: String,
            fallbackDeviceName: String,
            rawJson: String,
            artworkBitmap: Bitmap? = null,
            receivedElapsedRealtimeMs: Long = 0L
        ): DecryptedPcMediaState {
            val json = JSONObject(rawJson)
            val duration = json.optLong("duration_ms", json.optLong("durationMs", 0L)).coerceAtLeast(0L)
            val position = json.optLong("position_ms", json.optLong("positionMs", 0L))
                .coerceIn(0L, if (duration > 0L) duration else Long.MAX_VALUE)

            val rawArt = when {
                !json.isNull("artwork_base64") -> json.optString("artwork_base64", "")
                !json.isNull("artworkBase64") -> json.optString("artworkBase64", "")
                else -> ""
            }.ifBlank { null }

            return DecryptedPcMediaState(
                version = json.optInt("v", 1),
                deviceId = deviceId,
                timestampMs = json.optLong("timestamp_ms", System.currentTimeMillis()),
                deviceName = json.optString("device_name", fallbackDeviceName).ifBlank { fallbackDeviceName },
                sourceApp = json.optString("source_app", "Windows PC"),
                status = json.optString("status", "stopped").lowercase(),
                title = json.optString("title", ""),
                artist = json.optString("artist", ""),
                album = json.optString("album", ""),
                positionMs = position,
                durationMs = duration,
                volumePercent = json.optInt("volume_percent", json.optInt("volume", 50)).coerceIn(0, 100),
                isMuted = json.optBoolean("is_muted", false),
                canSeek = json.optBoolean("can_seek", duration > 0L),
                canNext = json.optBoolean("can_next", json.optBoolean("canSkipNext", true)),
                canPrevious = json.optBoolean("can_previous", json.optBoolean("canSkipPrevious", true)),
                artworkBase64 = rawArt,
                artworkBitmap = artworkBitmap,
                receivedElapsedRealtimeMs = receivedElapsedRealtimeMs
            )
        }
    }
}

data class ControlCommandPayloadV1(
    val action: String,
    val seekPositionMs: Long? = null,
    val volumePercent: Int? = null,
    val clientId: String? = null,
    val clientName: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun toJsonString(): String = JSONObject().apply {
        put("v", 1)
        put("timestamp_ms", timestampMs)
        put("action", action)
        if (seekPositionMs != null) {
            put("seek_position_ms", seekPositionMs)
        }
        if (volumePercent != null) {
            put("volume_percent", volumePercent.coerceIn(0, 100))
        }
        if (!clientId.isNullOrBlank()) {
            put("client_id", clientId)
        }
        if (!clientName.isNullOrBlank()) {
            put("client_name", clientName)
        }
    }.toString()
}
