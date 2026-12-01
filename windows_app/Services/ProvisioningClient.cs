using System.Net.Http;
using System.Net.Http.Json;
using System.Text.Json;
using Wavhop.Models;

namespace Wavhop.Services;

/// <summary>
/// Calls cloud_app's POST /api/v1/devices/register over HTTPS to provision a user_id,
/// device_id, and isolated Mosquitto Dynamic Security credentials, then generates a
/// local 256-bit AES-GCM key that never leaves the device except via the QR code.
/// </summary>
public sealed class ProvisioningClient
{
    private readonly HttpClient _httpClient;

    public ProvisioningClient(HttpClient? httpClient = null)
    {
        _httpClient = httpClient ?? new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(15)
        };
    }

    public async Task<StoredDeviceProfile> ProvisionOrOfflineFallbackAsync(
        StoredDeviceProfile currentProfile,
        CancellationToken cancellationToken = default)
    {
        if (currentProfile.IsPaired)
        {
            return currentProfile;
        }

        string deviceName = string.IsNullOrWhiteSpace(currentProfile.DeviceName)
            ? Environment.MachineName
            : currentProfile.DeviceName.Trim();

        var requestPayload = new DeviceRegistrationRequestDto
        {
            DeviceName = deviceName,
            ExistingUserId = currentProfile.UserId
        };

        try
        {
            using var response = await _httpClient.PostAsJsonAsync(
                currentProfile.ProvisioningApiUrl,
                requestPayload,
                cancellationToken);

            response.EnsureSuccessStatusCode();

            var dto = await response.Content.ReadFromJsonAsync<DeviceRegistrationResponseDto>(
                cancellationToken: cancellationToken)
                ?? throw new InvalidOperationException("Empty response from provisioning server.");

            currentProfile.DeviceName = deviceName;
            currentProfile.BrokerUrl = !string.IsNullOrWhiteSpace(dto.Broker) ? dto.Broker : currentProfile.BrokerUrl;
            currentProfile.UserId = dto.UserId;
            currentProfile.DeviceId = dto.DeviceId;
            currentProfile.PcMqttUsername = dto.PcUsername;
            currentProfile.PcMqttPassword = dto.PcPassword;
            currentProfile.PhoneMqttUsername = dto.PhoneUsername;
            currentProfile.PhoneMqttPassword = dto.PhonePassword;
            currentProfile.AesKeyBase64 = AesGcmCryptoService.GenerateKeyBase64();

            return currentProfile;
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[ProvisioningClient] Cloud API unreachable ({ex.Message}). Generating local cryptographic identity for QR pairing...");

            // Generate cryptographically random identity so QR pairing UI and offline/self-hosted testing
            // work seamlessly even before cloud_app DNS is pointed at a live domain.
            string userId = currentProfile.UserId ?? $"usr_{Convert.ToHexString(System.Security.Cryptography.RandomNumberGenerator.GetBytes(6)).ToLowerInvariant()}";
            string deviceId = $"dev_{Convert.ToHexString(System.Security.Cryptography.RandomNumberGenerator.GetBytes(6)).ToLowerInvariant()}";
            string randomPass = Convert.ToBase64String(System.Security.Cryptography.RandomNumberGenerator.GetBytes(24))
                .Replace("+", "A").Replace("/", "B").Replace("=", "");

            currentProfile.DeviceName = deviceName;
            currentProfile.UserId = userId;
            currentProfile.DeviceId = deviceId;
            currentProfile.PcMqttUsername = $"mqtt_pc_{deviceId}";
            currentProfile.PcMqttPassword = randomPass;
            currentProfile.PhoneMqttUsername = $"mqtt_{deviceId}";
            currentProfile.PhoneMqttPassword = randomPass;
            currentProfile.AesKeyBase64 = AesGcmCryptoService.GenerateKeyBase64();

            return currentProfile;
        }
    }
}
