package com.wavhop.app

import com.wavhop.app.crypto.AesGcmCrypto
import com.wavhop.app.data.ControlCommandPayloadV1
import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.data.PairedPcProfile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.GeneralSecurityException
import java.util.Base64

class AesGcmCryptoTest {

    // Deterministic 32-byte key (0x00..0x1F) and 12-byte IV (0xA0..0xAB) matching C# AesGcmCryptoServiceTests
    private val crossPlatformKeyBytes = ByteArray(32) { i -> i.toByte() }
    private val crossPlatformIvBytes = ByteArray(12) { i -> (0xA0 + i).toByte() }
    private val crossPlatformPlaintext = "{\"v\":1,\"action\":\"seek\",\"seek_position_ms\":90000}"

    @Test
    fun generateKeyBase64_producesValid32ByteKey() {
        val keyB64 = AesGcmCrypto.generateKeyBase64()
        val decoded = Base64.getDecoder().decode(keyB64)
        assertEquals(32, decoded.size)
    }

    @Test
    fun encryptAndDecrypt_roundTripsAndMatchesBinaryLayoutContract() {
        val keyB64 = AesGcmCrypto.generateKeyBase64()
        val stateJson = """
            {"v":1,"device_name":"Maarij's Laptop","status":"playing","title":"Your Cat","artwork_base64":"dGVzdA=="}
        """.trimIndent()

        val encryptedB64 = AesGcmCrypto.encrypt(stateJson, keyB64)
        val rawBytes = Base64.getDecoder().decode(encryptedB64)

        val expectedLength = 12 + stateJson.toByteArray(Charsets.UTF_8).size + 16
        assertEquals(expectedLength, rawBytes.size)

        val decrypted = AesGcmCrypto.decrypt(encryptedB64, keyB64)
        assertEquals(stateJson, decrypted)
    }

    @Test
    fun encrypt_usesRandomIvPerMessage() {
        val keyB64 = AesGcmCrypto.generateKeyBase64()
        val msg = ControlCommandPayloadV1(action = "play", timestampMs = 1731600001000L).toJsonString()

        val c1 = AesGcmCrypto.encrypt(msg, keyB64)
        val c2 = AesGcmCrypto.encrypt(msg, keyB64)
        assertNotEquals(c1, c2)
    }

    @Test
    fun decrypt_throwsGeneralSecurityException_whenTagOrCiphertextIsTampered() {
        val keyB64 = AesGcmCrypto.generateKeyBase64()
        val encryptedB64 = AesGcmCrypto.encrypt("{\"v\":1,\"action\":\"pause\"}", keyB64)

        val tampered = Base64.getDecoder().decode(encryptedB64)
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 0xFF).toByte()
        val tamperedB64 = Base64.getEncoder().encodeToString(tampered)

        try {
            AesGcmCrypto.decrypt(tamperedB64, keyB64)
            fail("Expected GeneralSecurityException when GCM tag is tampered")
        } catch (_: GeneralSecurityException) {
            // Expected
        }
    }

    @Test
    fun crossPlatformVector_matchesCSharpAesGcmBinaryLayout() {
        val keyB64 = Base64.getEncoder().encodeToString(crossPlatformKeyBytes)
        val encryptedB64 = AesGcmCrypto.encryptWithIv(
            crossPlatformPlaintext,
            crossPlatformKeyBytes,
            crossPlatformIvBytes
        )

        val combined = Base64.getDecoder().decode(encryptedB64)
        assertEquals(12 + crossPlatformPlaintext.length + 16, combined.size)
        assertArrayEquals(crossPlatformIvBytes, combined.copyOfRange(0, 12))

        val decrypted = AesGcmCrypto.decrypt(encryptedB64, keyB64)
        assertEquals(crossPlatformPlaintext, decrypted)
    }

    @Test
    fun qrCodeV1SchemaAndDecryptedStateWithArtwork_parseAccurately() {
        val keyB64 = Base64.getEncoder().encodeToString(crossPlatformKeyBytes)
        val qrJson = """
            {
              "v": 1,
              "broker": "mqtts://broker.example.com:8883",
              "user_id": "usr_9f8a7b6c5d4e",
              "device_id": "dev_1a2b3c4d5e6f",
              "device_name": "Maarij's Laptop",
              "username": "mqtt_dev_1a2b3c4d5e6f",
              "password": "high_entropy_random_password_1234",
              "aes_key": "$keyB64"
            }
        """.trimIndent()

        val profile = PairedPcProfile.fromQrOrStorageJson(qrJson)
        assertEquals("usr_9f8a7b6c5d4e", profile.userId)
        assertEquals("dev_1a2b3c4d5e6f", profile.deviceId)
        assertEquals("Maarij's Laptop", profile.deviceName)
        assertEquals("ssl://broker.example.com:8883", profile.pahoServerUri)
        assertEquals("media/users/usr_9f8a7b6c5d4e/devices/+/state", profile.wildcardStateTopic)
        assertEquals("media/users/usr_9f8a7b6c5d4e/devices/dev_1a2b3c4d5e6f/control", profile.controlTopic)

        val stateJson = """
            {
              "v": 1,
              "timestamp_ms": 1731600000000,
              "device_name": "Maarij's Laptop",
              "source_app": "YouTube Music",
              "status": "playing",
              "title": "Your Cat",
              "artist": "Slaughter Beach, Dog",
              "album": "Birdie",
              "position_ms": 153000,
              "duration_ms": 199000,
              "volume_percent": 65,
              "is_muted": false,
              "can_seek": true,
              "can_next": true,
              "can_previous": true,
              "artwork_base64": "iVBORw0KGgoAAAANSUhEUg=="
            }
        """.trimIndent()

        val parsedState = DecryptedPcMediaState.fromDecryptedJson(
            deviceId = profile.deviceId,
            fallbackDeviceName = profile.deviceName,
            rawJson = stateJson
        )
        assertTrue(parsedState.isPlaying)
        assertEquals("Maarij's Laptop", parsedState.deviceName)
        assertEquals("Your Cat", parsedState.title)
        assertEquals(65, parsedState.volumePercent)
        assertEquals("iVBORw0KGgoAAAANSUhEUg==", parsedState.artworkBase64)
    }
}
