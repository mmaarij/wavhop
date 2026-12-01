using System.Security.Cryptography;
using System.Text;
using Wavhop.Services;
using Xunit;

namespace Wavhop.Tests;

public class AesGcmCryptoServiceTests
{
    // Deterministic 32-byte key (0x00..0x1F) and 12-byte IV (0xA0..0xAB) shared with Android JUnit test suite
    private static readonly byte[] CrossPlatformKeyBytes = Enumerable.Range(0, 32).Select(i => (byte)i).ToArray();
    private static readonly byte[] CrossPlatformIvBytes = Enumerable.Range(0xA0, 12).Select(i => (byte)i).ToArray();
    private const string CrossPlatformPlaintext = "{\"v\":1,\"action\":\"seek\",\"seek_position_ms\":90000}";

    [Fact]
    public void GenerateKeyBase64_ProducesValid32ByteKey()
    {
        string keyB64 = AesGcmCryptoService.GenerateKeyBase64();
        byte[] decoded = Convert.FromBase64String(keyB64);
        Assert.Equal(32, decoded.Length);
    }

    [Fact]
    public void EncryptAndDecrypt_RoundTripsStateJsonAndPreservesBinaryLayout()
    {
        string keyB64 = AesGcmCryptoService.GenerateKeyBase64();
        string plaintext = "{\"v\":1,\"device_name\":\"Maarij's Laptop\",\"status\":\"playing\",\"title\":\"Your Cat\"}";

        string encryptedB64 = AesGcmCryptoService.Encrypt(plaintext, keyB64);
        byte[] raw = Convert.FromBase64String(encryptedB64);

        // Layout invariant: [12-byte IV][UTF-8 ciphertext][16-byte GCM tag]
        int expectedLength = 12 + Encoding.UTF8.GetByteCount(plaintext) + 16;
        Assert.Equal(expectedLength, raw.Length);

        string decrypted = AesGcmCryptoService.Decrypt(encryptedB64, keyB64);
        Assert.Equal(plaintext, decrypted);
    }

    [Fact]
    public void Encrypt_UsesRandomIv_ProducingDistinctCiphertextsForSamePlaintext()
    {
        string keyB64 = AesGcmCryptoService.GenerateKeyBase64();
        string plaintext = "{\"v\":1,\"status\":\"playing\"}";

        string first = AesGcmCryptoService.Encrypt(plaintext, keyB64);
        string second = AesGcmCryptoService.Encrypt(plaintext, keyB64);

        Assert.NotEqual(first, second);
    }

    [Fact]
    public void Decrypt_ThrowsCryptographicException_WhenCiphertextOrTagIsTampered()
    {
        string keyB64 = AesGcmCryptoService.GenerateKeyBase64();
        string encryptedB64 = AesGcmCryptoService.Encrypt("{\"v\":1,\"action\":\"play\"}", keyB64);

        byte[] tampered = Convert.FromBase64String(encryptedB64);
        tampered[^1] ^= 0xFF; // Flip last byte of 16-byte GCM authentication tag
        string tamperedB64 = Convert.ToBase64String(tampered);

        Assert.ThrowsAny<CryptographicException>(() =>
            AesGcmCryptoService.Decrypt(tamperedB64, keyB64));
    }

    [Fact]
    public void CrossPlatformTestVector_MatchesExactBinaryLayoutAndDecrypts()
    {
        string keyB64 = Convert.ToBase64String(CrossPlatformKeyBytes);
        string vectorB64 = AesGcmCryptoService.EncryptWithIv(
            CrossPlatformPlaintext,
            CrossPlatformKeyBytes,
            CrossPlatformIvBytes);

        byte[] combined = Convert.FromBase64String(vectorB64);
        Assert.Equal(12 + CrossPlatformPlaintext.Length + 16, combined.Length);
        Assert.Equal(CrossPlatformIvBytes, combined.Take(12).ToArray());

        string decrypted = AesGcmCryptoService.Decrypt(vectorB64, keyB64);
        Assert.Equal(CrossPlatformPlaintext, decrypted);
    }
}
