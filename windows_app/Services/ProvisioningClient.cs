using System.Net;
using System.Net.Http;
using System.Net.Http.Json;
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

    public async Task<StoredDeviceProfile> ProvisionAsync(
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

        using HttpResponseMessage response = await _httpClient.PostAsJsonAsync(
            currentProfile.ProvisioningApiUrl,
            requestPayload,
            cancellationToken);

        if (response.StatusCode == HttpStatusCode.TooManyRequests)
        {
            throw new InvalidOperationException(
                "Registration rate limit reached on this network IP (HTTP 429). Please wait a few minutes and try again.");
        }

        if (!response.IsSuccessStatusCode)
        {
            string body = await response.Content.ReadAsStringAsync(cancellationToken);
            throw new InvalidOperationException(
                $"Relay server rejected device registration (HTTP {(int)response.StatusCode} {response.ReasonPhrase}): {body}");
        }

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
}
