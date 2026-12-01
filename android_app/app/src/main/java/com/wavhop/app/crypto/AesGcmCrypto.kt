package com.wavhop.app.crypto

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Implements Wavhop's strict End-to-End Encryption (AES-256-GCM) contract:
 * Base64([12-byte random IV][UTF-8 JSON ciphertext][16-byte GCM authentication tag]).
 *
 * Byte-for-byte compatible with C# `Wavhop.Services.AesGcmCryptoService`.
 */
object AesGcmCrypto {
    const val KEY_SIZE_BYTES = 32 // 256-bit AES key
    const val IV_SIZE_BYTES = 12  // 96-bit GCM nonce
    const val TAG_SIZE_BYTES = 16 // 128-bit GCM auth tag
    private const val TAG_SIZE_BITS = TAG_SIZE_BYTES * 8
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    private val secureRandom = SecureRandom()

    fun generateKeyBase64(): String {
        val key = ByteArray(KEY_SIZE_BYTES)
        secureRandom.nextBytes(key)
        return Base64.getEncoder().encodeToString(key)
    }

    fun encrypt(plaintextJson: String, base64Key: String): String {
        val keyBytes = decodeAndValidateKey(base64Key)
        val iv = ByteArray(IV_SIZE_BYTES)
        secureRandom.nextBytes(iv)
        return encryptWithIv(plaintextJson, keyBytes, iv)
    }

    fun encryptWithIv(plaintextJson: String, keyBytes: ByteArray, ivBytes: ByteArray): String {
        require(keyBytes.size == KEY_SIZE_BYTES) {
            "AES-256-GCM key must be $KEY_SIZE_BYTES bytes, got ${keyBytes.size}"
        }
        require(ivBytes.size == IV_SIZE_BYTES) {
            "AES-256-GCM IV must be $IV_SIZE_BYTES bytes, got ${ivBytes.size}"
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val keySpec = SecretKeySpec(keyBytes, "AES")
        val gcmSpec = GCMParameterSpec(TAG_SIZE_BITS, ivBytes)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)

        val ciphertextWithTag = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))

        val combined = ByteArray(IV_SIZE_BYTES + ciphertextWithTag.size)
        System.arraycopy(ivBytes, 0, combined, 0, IV_SIZE_BYTES)
        System.arraycopy(ciphertextWithTag, 0, combined, IV_SIZE_BYTES, ciphertextWithTag.size)

        return Base64.getEncoder().encodeToString(combined)
    }

    fun decrypt(base64Payload: String, base64Key: String): String {
        require(base64Payload.isNotBlank()) { "Encrypted payload cannot be blank" }
        val keyBytes = decodeAndValidateKey(base64Key)
        val combined = Base64.getDecoder().decode(base64Payload.trim())

        if (combined.size < IV_SIZE_BYTES + TAG_SIZE_BYTES) {
            throw GeneralSecurityException("Encrypted payload is too short (${combined.size} bytes)")
        }

        val ivBytes = combined.copyOfRange(0, IV_SIZE_BYTES)
        val ciphertextWithTag = combined.copyOfRange(IV_SIZE_BYTES, combined.size)

        val cipher = Cipher.getInstance(TRANSFORMATION)
        val keySpec = SecretKeySpec(keyBytes, "AES")
        val gcmSpec = GCMParameterSpec(TAG_SIZE_BITS, ivBytes)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)

        val plaintextBytes = cipher.doFinal(ciphertextWithTag)
        return String(plaintextBytes, Charsets.UTF_8)
    }

    private fun decodeAndValidateKey(base64Key: String): ByteArray {
        require(base64Key.isNotBlank()) { "AES key cannot be blank" }
        val decoded = Base64.getDecoder().decode(base64Key.trim())
        require(decoded.size == KEY_SIZE_BYTES) {
            "AES-256-GCM key must be $KEY_SIZE_BYTES bytes, got ${decoded.size}"
        }
        return decoded
    }
}
