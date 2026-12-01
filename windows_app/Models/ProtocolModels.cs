using System.Text.Json.Serialization;

namespace Wavhop.Models;

/// <summary>
/// Strict v1 QR Code JSON Schema (GEMINI.md Section 3).
/// Embedded in the QR code scanned by the Android app.
/// </summary>
public sealed record QrPairingPayloadV1
{
    [JsonPropertyName("v")]
    public int Version { get; init; } = 1;

    [JsonPropertyName("broker")]
    public string Broker { get; init; } = string.Empty;

    [JsonPropertyName("user_id")]
    public string UserId { get; init; } = string.Empty;

    [JsonPropertyName("device_id")]
    public string DeviceId { get; init; } = string.Empty;

    [JsonPropertyName("device_name")]
    public string DeviceName { get; init; } = string.Empty;

    [JsonPropertyName("username")]
    public string Username { get; init; } = string.Empty;

    [JsonPropertyName("password")]
    public string Password { get; init; } = string.Empty;

    [JsonPropertyName("aes_key")]
    public string AesKey { get; init; } = string.Empty;
}

/// <summary>
/// Strict v1 Encrypted State Payload published to:
/// media/users/{user_id}/devices/{device_id}/state
/// </summary>
public sealed record EncryptedStatePayloadV1
{
    [JsonPropertyName("v")]
    public int Version { get; init; } = 1;

    [JsonPropertyName("timestamp_ms")]
    public long TimestampMs { get; init; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();

    [JsonPropertyName("device_name")]
    public string DeviceName { get; init; } = Environment.MachineName;

    [JsonPropertyName("source_app")]
    public string SourceApp { get; init; } = string.Empty;

    /// <summary>
    /// Allowed values: "playing" | "paused" | "stopped"
    /// </summary>
    [JsonPropertyName("status")]
    public string Status { get; init; } = "stopped";

    [JsonPropertyName("title")]
    public string Title { get; init; } = string.Empty;

    [JsonPropertyName("artist")]
    public string Artist { get; init; } = string.Empty;

    [JsonPropertyName("album")]
    public string Album { get; init; } = string.Empty;

    [JsonPropertyName("position_ms")]
    public long PositionMs { get; init; }

    [JsonPropertyName("duration_ms")]
    public long DurationMs { get; init; }

    [JsonPropertyName("volume_percent")]
    public int VolumePercent { get; init; }

    [JsonPropertyName("is_muted")]
    public bool IsMuted { get; init; }

    [JsonPropertyName("can_seek")]
    public bool CanSeek { get; init; }

    [JsonPropertyName("can_next")]
    public bool CanNext { get; init; }

    [JsonPropertyName("can_previous")]
    public bool CanPrevious { get; init; }

    /// <summary>
    /// Base64-encoded 300x300 JPEG album artwork thumbnail extracted from Windows SMTC.
    /// Encrypted along with the rest of the state JSON inside the AES-256-GCM payload.
    /// </summary>
    [JsonPropertyName("artwork_base64")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? ArtworkBase64 { get; init; }
}

/// <summary>
/// Strict v1 Encrypted Control Payload received on:
/// media/users/{user_id}/devices/{device_id}/control
/// </summary>
public sealed record EncryptedControlPayloadV1
{
    [JsonPropertyName("v")]
    public int Version { get; init; } = 1;

    [JsonPropertyName("timestamp_ms")]
    public long TimestampMs { get; init; }

    /// <summary>
    /// Allowed values: "play" | "pause" | "toggle" | "next" | "previous" | "seek" | "set_volume" | "mute_toggle"
    /// </summary>
    [JsonPropertyName("action")]
    public string Action { get; init; } = string.Empty;

    [JsonPropertyName("seek_position_ms")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public long? SeekPositionMs { get; init; }

    [JsonPropertyName("volume_percent")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public int? VolumePercent { get; init; }

    [JsonPropertyName("client_id")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? ClientId { get; init; }

    [JsonPropertyName("client_name")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? ClientName { get; init; }
}

public sealed record PairedAndroidClient
{
    public string ClientId { get; init; } = string.Empty;
    public string ClientName { get; init; } = "Android Device";
    public long LastSeenUtcMs { get; init; } = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
}

public sealed record DeviceRegistrationRequestDto
{
    [JsonPropertyName("device_name")]
    public string DeviceName { get; init; } = string.Empty;

    [JsonPropertyName("existing_user_id")]
    [JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)]
    public string? ExistingUserId { get; init; }
}

public sealed record DeviceRegistrationResponseDto
{
    [JsonPropertyName("v")]
    public int Version { get; init; } = 1;

    [JsonPropertyName("broker")]
    public string Broker { get; init; } = string.Empty;

    [JsonPropertyName("user_id")]
    public string UserId { get; init; } = string.Empty;

    [JsonPropertyName("device_id")]
    public string DeviceId { get; init; } = string.Empty;

    [JsonPropertyName("device_name")]
    public string DeviceName { get; init; } = string.Empty;

    [JsonPropertyName("username")]
    public string PhoneUsername { get; init; } = string.Empty;

    [JsonPropertyName("password")]
    public string PhonePassword { get; init; } = string.Empty;

    [JsonPropertyName("pc_username")]
    public string PcUsername { get; init; } = string.Empty;

    [JsonPropertyName("pc_password")]
    public string PcPassword { get; init; } = string.Empty;
}

/// <summary>
/// Persisted locally on disk encrypted with Windows DPAPI (ProtectedData).
/// Contains zero hardcoded credentials.
/// </summary>
public sealed record StoredDeviceProfile
{
    public string DeviceName { get; set; } = Environment.MachineName;
    public string ProvisioningApiUrl { get; set; } =
        Environment.GetEnvironmentVariable("WAVHOP_PROVISIONING_URL")
        ?? "https://wavhop.92-5-138-32.sslip.io/api/v1/devices/register";
    public string BrokerUrl { get; set; } =
        Environment.GetEnvironmentVariable("WAVHOP_BROKER_URL")
        ?? "mqtts://wavhop.92-5-138-32.sslip.io:8883";

    public string? UserId { get; set; }
    public string? DeviceId { get; set; }

    // Credentials for this Windows PC to connect to Mosquitto
    public string? PcMqttUsername { get; set; }
    public string? PcMqttPassword { get; set; }

    // Credentials embedded in the QR code for the Android Phone
    public string? PhoneMqttUsername { get; set; }
    public string? PhoneMqttPassword { get; set; }

    // 256-bit (32-byte) AES-GCM key generated strictly on this PC
    public string? AesKeyBase64 { get; set; }

    // Known paired Android devices that have connected using this PC's QR key
    public List<PairedAndroidClient> PairedClients { get; set; } = new();

    [JsonIgnore]
    public bool IsPaired =>
        !string.IsNullOrWhiteSpace(UserId) &&
        !string.IsNullOrWhiteSpace(DeviceId) &&
        !string.IsNullOrWhiteSpace(PcMqttUsername) &&
        !string.IsNullOrWhiteSpace(PcMqttPassword) &&
        !string.IsNullOrWhiteSpace(PhoneMqttUsername) &&
        !string.IsNullOrWhiteSpace(PhoneMqttPassword) &&
        !string.IsNullOrWhiteSpace(AesKeyBase64);

    [JsonIgnore]
    public string StateTopic => $"media/users/{UserId}/devices/{DeviceId}/state";

    [JsonIgnore]
    public string ControlTopic => $"media/users/{UserId}/devices/{DeviceId}/control";

    public (string Host, int Port) ParseBrokerEndpoint()
    {
        if (Uri.TryCreate(BrokerUrl, UriKind.Absolute, out var uri) && !string.IsNullOrWhiteSpace(uri.Host))
        {
            int port = uri.Port > 0 ? uri.Port : 8883;
            return (uri.Host, port);
        }
        return ("wavhop.92-5-138-32.sslip.io", 8883);
    }

    public QrPairingPayloadV1 ToQrPayload()
    {
        if (!IsPaired)
            throw new InvalidOperationException("Device profile is not yet provisioned/paired.");

        return new QrPairingPayloadV1
        {
            Version = 1,
            Broker = BrokerUrl,
            UserId = UserId!,
            DeviceId = DeviceId!,
            DeviceName = DeviceName,
            Username = PhoneMqttUsername!,
            Password = PhoneMqttPassword!,
            AesKey = AesKeyBase64!
        };
    }
}
