using System.Net.NetworkInformation;
using System.Security.Authentication;
using System.Text;
using System.Text.Json;
using Microsoft.Win32;
using MQTTnet;
using MQTTnet.Client;
using MQTTnet.Protocol;
using Wavhop.Models;
using Wavhop.Services;

namespace Wavhop;

public sealed class MqttBridgeService : IAsyncDisposable
{
    private readonly Func<StoredDeviceProfile> _profileProvider;
    private readonly GsmtcService _gsmtcService;
    private readonly IMqttClient _mqttClient;
    private readonly CancellationTokenSource _cts = new();
    private readonly SemaphoreSlim _connectLock = new(1, 1);
    private int _reconnectAttempt;
    private string _currentStatus = "Unpaired";

    public event Action<string>? ConnectionStatusChanged;
    public event Action? PairingConfirmed;
    public event Action<string, string>? ClientSeen;
    public event Action<string>? ClientUnpaired;

    public string CurrentStatus
    {
        get => _currentStatus;
        private set
        {
            if (_currentStatus != value)
            {
                _currentStatus = value;
                ConnectionStatusChanged?.Invoke(value);
            }
        }
    }

    public MqttBridgeService(Func<StoredDeviceProfile> profileProvider, GsmtcService gsmtcService)
    {
        _profileProvider = profileProvider;
        _gsmtcService = gsmtcService;

        var factory = new MqttFactory();
        _mqttClient = factory.CreateMqttClient();

        _mqttClient.ConnectedAsync += OnConnectedAsync;
        _mqttClient.DisconnectedAsync += OnDisconnectedAsync;
        _mqttClient.ApplicationMessageReceivedAsync += OnMessageReceivedAsync;

        _gsmtcService.StateChanged += PublishStateAsync;
        NetworkChange.NetworkAddressChanged += OnNetworkAddressChanged;
        SystemEvents.PowerModeChanged += OnPowerModeChanged;
        SystemEvents.SessionEnding += OnSessionEnding;
    }

    private EncryptedStatePayloadV1 CreateStoppedPayload(StoredDeviceProfile profile) => new()
    {
        Version = 1,
        TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
        DeviceName = string.IsNullOrWhiteSpace(profile.DeviceName) ? Environment.MachineName : profile.DeviceName,
        SourceApp = string.Empty,
        Status = "stopped",
        Title = string.Empty,
        Artist = string.Empty,
        Album = string.Empty,
        PositionMs = 0,
        DurationMs = 0,
        VolumePercent = 0,
        IsMuted = false,
        CanSeek = false,
        CanNext = false,
        CanPrevious = false,
        ArtworkBase64 = null
    };

    private MqttClientOptions BuildMqttOptions(StoredDeviceProfile profile)
    {
        var (host, port) = profile.ParseBrokerEndpoint();
        string stoppedJson = JsonSerializer.Serialize(CreateStoppedPayload(profile));
        string encryptedLwtBase64 = AesGcmCryptoService.Encrypt(stoppedJson, profile.AesKeyBase64!);

        return new MqttClientOptionsBuilder()
            .WithClientId($"wavhop-win-{profile.DeviceId}-{Environment.MachineName}")
            .WithTcpServer(host, port)
            .WithCredentials(profile.PcMqttUsername, profile.PcMqttPassword)
            .WithCleanSession(true)
            .WithKeepAlivePeriod(TimeSpan.FromSeconds(15))
            .WithWillTopic(profile.StateTopic)
            .WithWillPayload(Encoding.UTF8.GetBytes(encryptedLwtBase64))
            .WithWillQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
            .WithWillRetain(true)
            .WithTlsOptions(tls =>
            {
                tls.UseTls(true);
                tls.WithSslProtocols(SslProtocols.Tls12 | SslProtocols.Tls13);
            })
            .Build();
    }

    private async void OnPowerModeChanged(object sender, PowerModeChangedEventArgs e)
    {
        if (_cts.IsCancellationRequested)
            return;

        var profile = _profileProvider();
        if (!profile.IsPaired)
            return;

        if (e.Mode == PowerModes.Suspend)
        {
            await PublishOfflineAndDisconnectAsync();
        }
        else if (e.Mode == PowerModes.Resume)
        {
            await ConnectWithBackoffAsync(_cts.Token);
        }
    }

    private void OnSessionEnding(object sender, SessionEndingEventArgs e)
    {
        try
        {
            PublishOfflineAndDisconnectAsync().GetAwaiter().GetResult();
        }
        catch
        {
        }
    }

    public async Task PublishOfflineAndDisconnectAsync()
    {
        var profile = _profileProvider();
        if (!_mqttClient.IsConnected || !profile.IsPaired)
            return;

        try
        {
            using var shutdownCts = new CancellationTokenSource(TimeSpan.FromSeconds(3));
            await PublishStateInternalAsync(CreateStoppedPayload(profile), shutdownCts.Token);
            await _mqttClient.DisconnectAsync(cancellationToken: shutdownCts.Token);
        }
        catch
        {
            // Broker LWT acts as fallback if the network has already dropped
        }
    }

    private async void OnNetworkAddressChanged(object? sender, EventArgs e)
    {
        if (_cts.IsCancellationRequested || _mqttClient.IsConnected)
            return;

        if (_profileProvider().IsPaired)
        {
            await ConnectWithBackoffAsync(_cts.Token);
        }
    }

    public async Task StartAsync(CancellationToken cancellationToken = default)
    {
        if (!_profileProvider().IsPaired)
        {
            CurrentStatus = "Unpaired";
            return;
        }
        await ConnectWithBackoffAsync(cancellationToken);
    }

    public async Task PublishUnpairAndDisconnectAsync()
    {
        var profile = _profileProvider();
        if (profile.IsPaired && !string.IsNullOrWhiteSpace(profile.AesKeyBase64))
        {
            try
            {
                if (!_mqttClient.IsConnected)
                {
                    var options = BuildMqttOptions(profile);
                    using var timeoutCts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                    await _mqttClient.ConnectAsync(options, timeoutCts.Token);
                }

                if (_mqttClient.IsConnected)
                {
                    var unpairPayload = CreateStoppedPayload(profile) with
                    {
                        Status = "unpaired",
                        TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                    };
                    string json = JsonSerializer.Serialize(unpairPayload);
                    string encryptedBase64 = AesGcmCryptoService.Encrypt(json, profile.AesKeyBase64);

                    var message = new MqttApplicationMessageBuilder()
                        .WithTopic(profile.StateTopic)
                        .WithPayload(Encoding.UTF8.GetBytes(encryptedBase64))
                        .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
                        .WithRetainFlag(true)
                        .Build();

                    using var publishCts = new CancellationTokenSource(TimeSpan.FromSeconds(5));
                    await _mqttClient.PublishAsync(message, publishCts.Token);
                    await _mqttClient.DisconnectAsync(cancellationToken: publishCts.Token);
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[MqttBridge] Warning publishing unpair notice: {ex.Message}");
            }
        }

        _reconnectAttempt = 0;
        CurrentStatus = "Unpaired";
    }

    public async Task ReconnectWithNewProfileAsync()
    {
        try
        {
            if (_mqttClient.IsConnected)
            {
                await _mqttClient.DisconnectAsync();
            }
        }
        catch
        {
        }

        _reconnectAttempt = 0;
        var profile = _profileProvider();
        if (!profile.IsPaired)
        {
            CurrentStatus = "Unpaired";
            return;
        }

        _ = ConnectWithBackoffAsync(_cts.Token);
    }

    private async Task ConnectWithBackoffAsync(CancellationToken cancellationToken)
    {
        if (!await _connectLock.WaitAsync(0, cancellationToken))
            return;

        try
        {
            while (!cancellationToken.IsCancellationRequested && !_mqttClient.IsConnected)
            {
                var profile = _profileProvider();
                if (!profile.IsPaired)
                {
                    CurrentStatus = "Unpaired";
                    return;
                }

                try
                {
                    CurrentStatus = _reconnectAttempt == 0 ? "Connecting..." : "Reconnecting...";
                    var options = BuildMqttOptions(profile);
                    var result = await _mqttClient.ConnectAsync(options, cancellationToken);
                    if (result.ResultCode == MqttClientConnectResultCode.NotAuthorized ||
                        result.ResultCode == MqttClientConnectResultCode.BadUserNameOrPassword)
                    {
                        CurrentStatus = "Auth Failed (Reset)";
                        return;
                    }
                    _reconnectAttempt = 0;
                    CurrentStatus = "Connected";
                }
                catch (Exception ex)
                {
                    if (ex.Message.Contains("NotAuthorized", StringComparison.OrdinalIgnoreCase) ||
                        ex.Message.Contains("BadUserNameOrPassword", StringComparison.OrdinalIgnoreCase))
                    {
                        CurrentStatus = "Auth Failed (Reset)";
                        return;
                    }
                    _reconnectAttempt++;
                    CurrentStatus = "Reconnecting...";
                    int delaySeconds = Math.Min(30, (int)Math.Pow(2, Math.Min(_reconnectAttempt, 5)));
                    Console.Error.WriteLine($"[MqttBridge] Connection failed ({ex.Message}). Retrying in {delaySeconds}s...");
                    await Task.Delay(TimeSpan.FromSeconds(delaySeconds), cancellationToken);
                }
            }
        }
        catch (OperationCanceledException)
        {
        }
        finally
        {
            _connectLock.Release();
        }
    }

    private async Task OnConnectedAsync(MqttClientConnectedEventArgs args)
    {
        CurrentStatus = "Connected";
        var profile = _profileProvider();
        if (!profile.IsPaired)
            return;

        var subscribeOptions = new MqttFactory()
            .CreateSubscribeOptionsBuilder()
            .WithTopicFilter(f =>
            {
                f.WithTopic(profile.ControlTopic);
                f.WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce);
            })
            .Build();

        await _mqttClient.SubscribeAsync(subscribeOptions, _cts.Token);

        var initialState = await _gsmtcService.GetCurrentStateAsync();
        await PublishStateAsync(initialState);
    }

    private async Task OnDisconnectedAsync(MqttClientDisconnectedEventArgs args)
    {
        if (_cts.IsCancellationRequested)
            return;

        var profile = _profileProvider();
        if (!profile.IsPaired)
        {
            CurrentStatus = "Unpaired";
            return;
        }

        CurrentStatus = "Reconnecting...";
        await ConnectWithBackoffAsync(_cts.Token);
    }

    private async Task OnMessageReceivedAsync(MqttApplicationMessageReceivedEventArgs args)
    {
        var profile = _profileProvider();
        if (!profile.IsPaired || string.IsNullOrWhiteSpace(profile.AesKeyBase64))
            return;

        string encryptedBase64 = args.ApplicationMessage.ConvertPayloadToString()?.Trim() ?? string.Empty;
        if (string.IsNullOrEmpty(encryptedBase64))
            return;

        try
        {
            string decryptedJson = AesGcmCryptoService.Decrypt(encryptedBase64, profile.AesKeyBase64);
            var control = JsonSerializer.Deserialize<EncryptedControlPayloadV1>(decryptedJson);
            if (control != null)
            {
                if (string.Equals(control.Action, "client_unpaired", StringComparison.OrdinalIgnoreCase))
                {
                    if (!string.IsNullOrWhiteSpace(control.ClientId))
                    {
                        ClientUnpaired?.Invoke(control.ClientId.Trim());
                    }
                    return;
                }

                // Track the paired Android device's ID and friendly name
                if (!string.IsNullOrWhiteSpace(control.ClientId))
                {
                    string friendlyName = string.IsNullOrWhiteSpace(control.ClientName)
                        ? "Android Device"
                        : control.ClientName.Trim();
                    ClientSeen?.Invoke(control.ClientId.Trim(), friendlyName);
                }

                // Any valid AES-256-GCM decrypted message proves the Android phone holds this PC's QR key
                PairingConfirmed?.Invoke();

                if (string.Equals(control.Action, "pair_ack", StringComparison.OrdinalIgnoreCase))
                {
                    await _gsmtcService.BroadcastCurrentStateAsync(forceRefreshThumbnail: true);
                    return;
                }

                // Ignore stale transport/volume commands older than 15 seconds so queued clicks never fire late
                if (control.TimestampMs > 0)
                {
                    long ageMs = Math.Abs(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - control.TimestampMs);
                    if (ageMs > 15_000)
                    {
                        Console.WriteLine($"[MqttBridge] Dropping stale control command '{control.Action}' ({ageMs}ms old).");
                        return;
                    }
                }

                await _gsmtcService.ExecuteControlAsync(control);
            }
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[MqttBridge] Failed to decrypt or process incoming control payload: {ex.Message}");
        }
    }

    public Task PublishStateAsync(EncryptedStatePayloadV1 state) =>
        PublishStateInternalAsync(state, _cts.Token);

    private async Task PublishStateInternalAsync(EncryptedStatePayloadV1 state, CancellationToken cancellationToken)
    {
        if (!_mqttClient.IsConnected)
            return;

        var profile = _profileProvider();
        if (!profile.IsPaired || string.IsNullOrWhiteSpace(profile.AesKeyBase64))
            return;

        try
        {
            var outgoing = state with
            {
                DeviceName = string.IsNullOrWhiteSpace(profile.DeviceName) ? Environment.MachineName : profile.DeviceName,
                TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            };

            string json = JsonSerializer.Serialize(outgoing);
            string encryptedBase64 = AesGcmCryptoService.Encrypt(json, profile.AesKeyBase64);

            var message = new MqttApplicationMessageBuilder()
                .WithTopic(profile.StateTopic)
                .WithPayload(Encoding.UTF8.GetBytes(encryptedBase64))
                .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
                .WithRetainFlag(true)
                .Build();

            await _mqttClient.PublishAsync(message, cancellationToken);
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[MqttBridge] Failed to publish encrypted state: {ex.Message}");
        }
    }

    public async ValueTask DisposeAsync()
    {
        SystemEvents.PowerModeChanged -= OnPowerModeChanged;
        SystemEvents.SessionEnding -= OnSessionEnding;
        NetworkChange.NetworkAddressChanged -= OnNetworkAddressChanged;
        _gsmtcService.StateChanged -= PublishStateAsync;

        // Publish retained "stopped" BEFORE cancelling _cts so paired Android devices dismiss controls immediately
        await PublishOfflineAndDisconnectAsync();

        _cts.Cancel();
        _mqttClient.Dispose();
        _cts.Dispose();
    }
}
