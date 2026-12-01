using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Wavhop.Models;

namespace Wavhop.Services;

/// <summary>
/// Persists the paired device configuration, MQTT credentials, and local 256-bit AES key
/// encrypted on disk using Windows DPAPI (ProtectedData) scoped to CurrentUser.
/// </summary>
public sealed class SecureStorageService
{
    private static readonly byte[] DpapiEntropy = Encoding.UTF8.GetBytes("Wavhop.DPAPI.v1");
    private readonly string _storageFilePath;

    public SecureStorageService(string? customFilePath = null)
    {
        if (!string.IsNullOrWhiteSpace(customFilePath))
        {
            _storageFilePath = customFilePath;
        }
        else
        {
            string appData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
            string dir = Path.Combine(appData, "Wavhop");
            Directory.CreateDirectory(dir);
            _storageFilePath = Path.Combine(dir, "device_profile.dpapi");
        }
    }

    public StoredDeviceProfile LoadOrCreateDefault()
    {
        if (!File.Exists(_storageFilePath))
            return new StoredDeviceProfile();

        try
        {
            byte[] encryptedBytes = File.ReadAllBytes(_storageFilePath);
            byte[] plaintextBytes = ProtectedData.Unprotect(
                encryptedBytes,
                DpapiEntropy,
                DataProtectionScope.CurrentUser);

            string json = Encoding.UTF8.GetString(plaintextBytes);
            var loaded = JsonSerializer.Deserialize<StoredDeviceProfile>(json) ?? new StoredDeviceProfile();
            if (loaded.BrokerUrl.Contains("broker.example.com", StringComparison.OrdinalIgnoreCase) ||
                loaded.ProvisioningApiUrl.Contains("broker.example.com", StringComparison.OrdinalIgnoreCase))
            {
                loaded.ProvisioningApiUrl = "https://wavhop.92-5-138-32.sslip.io/api/v1/devices/register";
                loaded.BrokerUrl = "mqtts://wavhop.92-5-138-32.sslip.io:8883";
                loaded.UserId = null;
                loaded.DeviceId = null;
                Save(loaded);
            }
            return loaded;
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[SecureStorage] Could not decrypt existing profile, starting fresh: {ex.Message}");
            return new StoredDeviceProfile();
        }
    }

    public void Save(StoredDeviceProfile profile)
    {
        if (profile == null)
            throw new ArgumentNullException(nameof(profile));

        string? directory = Path.GetDirectoryName(_storageFilePath);
        if (!string.IsNullOrWhiteSpace(directory))
        {
            Directory.CreateDirectory(directory);
        }

        string json = JsonSerializer.Serialize(profile);
        byte[] plaintextBytes = Encoding.UTF8.GetBytes(json);
        byte[] encryptedBytes = ProtectedData.Protect(
            plaintextBytes,
            DpapiEntropy,
            DataProtectionScope.CurrentUser);

        File.WriteAllBytes(_storageFilePath, encryptedBytes);
    }

    public void ResetProfile(string preservedDeviceName, string preservedProvisioningUrl, string preservedBrokerUrl)
    {
        if (File.Exists(_storageFilePath))
        {
            try
            {
                File.Delete(_storageFilePath);
            }
            catch
            {
                // Ignore delete error and overwrite below
            }
        }

        Save(new StoredDeviceProfile
        {
            DeviceName = string.IsNullOrWhiteSpace(preservedDeviceName) ? Environment.MachineName : preservedDeviceName,
            ProvisioningApiUrl = preservedProvisioningUrl,
            BrokerUrl = preservedBrokerUrl
        });
    }
}
