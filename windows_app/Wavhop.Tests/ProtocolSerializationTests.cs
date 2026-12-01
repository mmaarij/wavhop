using System.Text.Json;
using Wavhop.Models;
using Xunit;

namespace Wavhop.Tests;

public class ProtocolSerializationTests
{
    [Fact]
    public void QrPairingPayloadV1_SerializesToExactGeminiSpecificationFieldNames()
    {
        var qr = new QrPairingPayloadV1
        {
            Version = 1,
            Broker = "mqtts://broker.example.com:8883",
            UserId = "usr_9f8a7b6c5d4e",
            DeviceId = "dev_1a2b3c4d5e6f",
            DeviceName = "Maarij's Laptop",
            Username = "mqtt_dev_1a2b3c4d5e6f",
            Password = "high_entropy_random_password",
            AesKey = "base64_encoded_32_byte_key"
        };

        string json = JsonSerializer.Serialize(qr);
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;

        Assert.Equal(1, root.GetProperty("v").GetInt32());
        Assert.Equal("mqtts://broker.example.com:8883", root.GetProperty("broker").GetString());
        Assert.Equal("usr_9f8a7b6c5d4e", root.GetProperty("user_id").GetString());
        Assert.Equal("dev_1a2b3c4d5e6f", root.GetProperty("device_id").GetString());
        Assert.Equal("Maarij's Laptop", root.GetProperty("device_name").GetString());
        Assert.Equal("mqtt_dev_1a2b3c4d5e6f", root.GetProperty("username").GetString());
        Assert.Equal("high_entropy_random_password", root.GetProperty("password").GetString());
        Assert.Equal("base64_encoded_32_byte_key", root.GetProperty("aes_key").GetString());
    }

    [Fact]
    public void EncryptedStatePayloadV1_SerializesToExactGeminiSpecificationWithArtwork()
    {
        var state = new EncryptedStatePayloadV1
        {
            Version = 1,
            TimestampMs = 1731600000000L,
            DeviceName = "Maarij's Laptop",
            SourceApp = "YouTube Music",
            Status = "playing",
            Title = "Your Cat",
            Artist = "Slaughter Beach, Dog",
            Album = "Birdie",
            PositionMs = 153000,
            DurationMs = 199000,
            VolumePercent = 65,
            IsMuted = false,
            CanSeek = true,
            CanNext = true,
            CanPrevious = true,
            ArtworkBase64 = "iVBORw0KGgoAAAANSUhEUg=="
        };

        string json = JsonSerializer.Serialize(state);
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;

        Assert.Equal(1, root.GetProperty("v").GetInt32());
        Assert.Equal(1731600000000L, root.GetProperty("timestamp_ms").GetInt64());
        Assert.Equal("Maarij's Laptop", root.GetProperty("device_name").GetString());
        Assert.Equal("YouTube Music", root.GetProperty("source_app").GetString());
        Assert.Equal("playing", root.GetProperty("status").GetString());
        Assert.Equal("Your Cat", root.GetProperty("title").GetString());
        Assert.Equal("Slaughter Beach, Dog", root.GetProperty("artist").GetString());
        Assert.Equal("Birdie", root.GetProperty("album").GetString());
        Assert.Equal(153000, root.GetProperty("position_ms").GetInt64());
        Assert.Equal(199000, root.GetProperty("duration_ms").GetInt64());
        Assert.Equal(65, root.GetProperty("volume_percent").GetInt32());
        Assert.False(root.GetProperty("is_muted").GetBoolean());
        Assert.True(root.GetProperty("can_seek").GetBoolean());
        Assert.True(root.GetProperty("can_next").GetBoolean());
        Assert.True(root.GetProperty("can_previous").GetBoolean());
        Assert.Equal("iVBORw0KGgoAAAANSUhEUg==", root.GetProperty("artwork_base64").GetString());
    }

    [Fact]
    public void EncryptedControlPayloadV1_DeserializesSeekAndVolumeActions()
    {
        const string json = """
        {
          "v": 1,
          "timestamp_ms": 1731600001000,
          "action": "seek",
          "seek_position_ms": 90000,
          "volume_percent": 50
        }
        """;

        var control = JsonSerializer.Deserialize<EncryptedControlPayloadV1>(json);
        Assert.NotNull(control);
        Assert.Equal(1, control.Version);
        Assert.Equal(1731600001000L, control.TimestampMs);
        Assert.Equal("seek", control.Action);
        Assert.Equal(90000L, control.SeekPositionMs);
        Assert.Equal(50, control.VolumePercent);
    }
}
