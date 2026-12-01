using System.Security.Cryptography;
using System.Text;

namespace Wavhop.Services;

/// <summary>
/// Implements Wavhop's strict End-to-End Encryption (AES-256-GCM) contract:
/// Base64([12-byte random IV][UTF-8 JSON ciphertext][16-byte GCM authentication tag]).
/// </summary>
public static class AesGcmCryptoService
{
    public const int KeySizeBytes = 32; // 256-bit
    public const int IvSizeBytes = 12;  // 96-bit standard GCM nonce
    public const int TagSizeBytes = 16; // 128-bit GCM auth tag

    public static string GenerateKeyBase64()
    {
        byte[] key = new byte[KeySizeBytes];
        RandomNumberGenerator.Fill(key);
        return Convert.ToBase64String(key);
    }

    public static string Encrypt(string plaintextJson, string base64Key)
    {
        if (plaintextJson == null)
            throw new ArgumentNullException(nameof(plaintextJson));

        byte[] key = DecodeAndValidateKey(base64Key);
        byte[] iv = new byte[IvSizeBytes];
        RandomNumberGenerator.Fill(iv);

        return EncryptWithIv(plaintextJson, key, iv);
    }

    public static string EncryptWithIv(string plaintextJson, byte[] key, byte[] iv)
    {
        if (key == null || key.Length != KeySizeBytes)
            throw new ArgumentException($"AES-256-GCM key must be exactly {KeySizeBytes} bytes.", nameof(key));
        if (iv == null || iv.Length != IvSizeBytes)
            throw new ArgumentException($"AES-256-GCM IV must be exactly {IvSizeBytes} bytes.", nameof(iv));

        byte[] plaintextBytes = Encoding.UTF8.GetBytes(plaintextJson);
        byte[] ciphertext = new byte[plaintextBytes.Length];
        byte[] tag = new byte[TagSizeBytes];

        using var aesGcm = new AesGcm(key, TagSizeBytes);
        aesGcm.Encrypt(iv, plaintextBytes, ciphertext, tag);

        // Layout: [12-byte IV][UTF-8 JSON ciphertext][16-byte GCM authentication tag]
        byte[] combined = new byte[IvSizeBytes + ciphertext.Length + TagSizeBytes];
        Buffer.BlockCopy(iv, 0, combined, 0, IvSizeBytes);
        Buffer.BlockCopy(ciphertext, 0, combined, IvSizeBytes, ciphertext.Length);
        Buffer.BlockCopy(tag, 0, combined, IvSizeBytes + ciphertext.Length, TagSizeBytes);

        return Convert.ToBase64String(combined);
    }

    public static string Decrypt(string base64Payload, string base64Key)
    {
        if (string.IsNullOrWhiteSpace(base64Payload))
            throw new ArgumentException("Encrypted payload cannot be empty.", nameof(base64Payload));

        byte[] key = DecodeAndValidateKey(base64Key);
        byte[] combined = Convert.FromBase64String(base64Payload);

        if (combined.Length < IvSizeBytes + TagSizeBytes)
            throw new CryptographicException("Encrypted payload is too short to contain a valid IV and GCM tag.");

        int ciphertextLength = combined.Length - IvSizeBytes - TagSizeBytes;

        ReadOnlySpan<byte> combinedSpan = combined;
        ReadOnlySpan<byte> iv = combinedSpan.Slice(0, IvSizeBytes);
        ReadOnlySpan<byte> ciphertext = combinedSpan.Slice(IvSizeBytes, ciphertextLength);
        ReadOnlySpan<byte> tag = combinedSpan.Slice(IvSizeBytes + ciphertextLength, TagSizeBytes);

        byte[] plaintextBytes = new byte[ciphertextLength];
        using var aesGcm = new AesGcm(key, TagSizeBytes);
        aesGcm.Decrypt(iv, ciphertext, tag, plaintextBytes);

        return Encoding.UTF8.GetString(plaintextBytes);
    }

    private static byte[] DecodeAndValidateKey(string base64Key)
    {
        if (string.IsNullOrWhiteSpace(base64Key))
            throw new ArgumentException("AES key cannot be empty.", nameof(base64Key));

        byte[] key = Convert.FromBase64String(base64Key);
        if (key.Length != KeySizeBytes)
            throw new ArgumentException($"AES-256-GCM key must be {KeySizeBytes} bytes, but got {key.Length} bytes.", nameof(base64Key));

        return key;
    }
}
