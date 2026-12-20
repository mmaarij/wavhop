using NAudio.CoreAudioApi;
using NAudio.CoreAudioApi.Interfaces;

namespace Wavhop;

public sealed class AudioVolumeController : IMMNotificationClient, IDisposable
{
    private readonly object _syncLock = new();
    private MMDeviceEnumerator? _enumerator;
    private MMDevice? _defaultDevice;
    private string? _currentDeviceId;
    private volatile int _lastReportedVolume = -1;
    private volatile bool _lastReportedMuted;
    private bool _disposed;

    public event Action<int, bool>? VolumeOrMuteChanged;

    public AudioVolumeController()
    {
        InitializeEnumeratorAndDevice();
    }

    private void InitializeEnumeratorAndDevice()
    {
        lock (_syncLock)
        {
            try
            {
                CleanupAll();
                _enumerator = new MMDeviceEnumerator();
                _enumerator.RegisterEndpointNotificationCallback(this);
                AttachToCurrentDefaultDeviceLocked();
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[AudioVolumeController] Warning: Could not initialize audio enumerator: {ex.Message}");
            }
        }
    }

    private MMDevice? AttachToCurrentDefaultDeviceLocked()
    {
        try
        {
            if (_enumerator == null)
            {
                _enumerator = new MMDeviceEnumerator();
                _enumerator.RegisterEndpointNotificationCallback(this);
            }

            MMDevice latestDefault = _enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);

            if (_defaultDevice != null && _currentDeviceId == latestDefault.ID)
            {
                latestDefault.Dispose();
                return _defaultDevice;
            }

            CleanupDeviceLocked();

            _defaultDevice = latestDefault;
            _currentDeviceId = _defaultDevice.ID;
            _defaultDevice.AudioEndpointVolume.OnVolumeNotification += OnVolumeNotification;

            Console.WriteLine($"[AudioVolumeController] Active output device switched to: {_defaultDevice.FriendlyName}");
            return _defaultDevice;
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[AudioVolumeController] Warning attaching to default audio endpoint: {ex.Message}");
            CleanupDeviceLocked();
            return null;
        }
    }

    private void OnVolumeNotification(AudioVolumeNotificationData data)
    {
        int currentPct = Math.Clamp((int)Math.Round(data.MasterVolume * 100f), 0, 100);
        bool currentMuted = data.Muted;
        if (currentPct != _lastReportedVolume || currentMuted != _lastReportedMuted)
        {
            _lastReportedVolume = currentPct;
            _lastReportedMuted = currentMuted;
            VolumeOrMuteChanged?.Invoke(currentPct, currentMuted);
        }
    }

    public (int VolumePercent, bool IsMuted) GetMasterVolumeState()
    {
        lock (_syncLock)
        {
            try
            {
                var device = AttachToCurrentDefaultDeviceLocked();
                if (device != null)
                {
                    float scalar = device.AudioEndpointVolume.MasterVolumeLevelScalar;
                    int pct = Math.Clamp((int)Math.Round(scalar * 100f), 0, 100);
                    bool muted = device.AudioEndpointVolume.Mute;
                    _lastReportedVolume = pct;
                    _lastReportedMuted = muted;
                    return (pct, muted);
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[AudioVolumeController] Error reading master volume, reinitializing: {ex.Message}");
                InitializeEnumeratorAndDevice();
            }

            return (0, false);
        }
    }

    public int GetMasterVolumePercentage() => GetMasterVolumeState().VolumePercent;

    public bool GetIsMuted() => GetMasterVolumeState().IsMuted;

    public void SetMasterVolumePercentage(int percentage)
    {
        lock (_syncLock)
        {
            int clamped = Math.Clamp(percentage, 0, 100);
            float scalar = clamped / 100f;

            try
            {
                var device = AttachToCurrentDefaultDeviceLocked();
                if (device != null)
                {
                    if (device.AudioEndpointVolume.Mute && clamped > 0)
                    {
                        _lastReportedMuted = false;
                        device.AudioEndpointVolume.Mute = false;
                    }
                    // Record target BEFORE writing COM scalar so synchronous OnVolumeNotification
                    // does not fire a duplicate VolumeOrMuteChanged broadcast on remote set_volume.
                    _lastReportedVolume = clamped;
                    device.AudioEndpointVolume.MasterVolumeLevelScalar = scalar;
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[AudioVolumeController] Error setting master volume: {ex.Message}");
                InitializeEnumeratorAndDevice();
            }
        }
    }

    public void ToggleMute()
    {
        lock (_syncLock)
        {
            try
            {
                var device = AttachToCurrentDefaultDeviceLocked();
                if (device != null)
                {
                    bool newMuted = !device.AudioEndpointVolume.Mute;
                    _lastReportedMuted = newMuted;
                    device.AudioEndpointVolume.Mute = newMuted;
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[AudioVolumeController] Error toggling mute: {ex.Message}");
                InitializeEnumeratorAndDevice();
            }
        }
    }

    public void AdjustMasterVolume(int deltaPercentage)
    {
        int current = GetMasterVolumePercentage();
        SetMasterVolumePercentage(current + deltaPercentage);
    }

    public void OnDefaultDeviceChanged(DataFlow flow, Role role, string defaultDeviceId)
    {
        if (_disposed || flow != DataFlow.Render)
            return;

        if (role == Role.Multimedia || role == Role.Console)
        {
            _ = Task.Run(() =>
            {
                try
                {
                    (int vol, bool muted) state;
                    lock (_syncLock)
                    {
                        AttachToCurrentDefaultDeviceLocked();
                        state = GetMasterVolumeState();
                    }
                    VolumeOrMuteChanged?.Invoke(state.vol, state.muted);
                }
                catch (Exception ex)
                {
                    Console.Error.WriteLine($"[AudioVolumeController] Error handling default device change: {ex.Message}");
                }
            });
        }
    }

    public void OnDeviceStateChanged(string deviceId, DeviceState newState) { }
    public void OnDeviceAdded(string pwstrDeviceId) { }
    public void OnDeviceRemoved(string deviceId) { }
    public void OnPropertyValueChanged(string pwstrDeviceId, PropertyKey key) { }

    private void CleanupDeviceLocked()
    {
        if (_defaultDevice != null)
        {
            try
            {
                _defaultDevice.AudioEndpointVolume.OnVolumeNotification -= OnVolumeNotification;
                _defaultDevice.Dispose();
            }
            catch
            {
            }
            _defaultDevice = null;
        }
        _currentDeviceId = null;
    }

    private void CleanupAll()
    {
        CleanupDeviceLocked();

        if (_enumerator != null)
        {
            try
            {
                _enumerator.UnregisterEndpointNotificationCallback(this);
                _enumerator.Dispose();
            }
            catch
            {
            }
            _enumerator = null;
        }
    }

    public void Dispose()
    {
        if (_disposed) return;
        lock (_syncLock)
        {
            _disposed = true;
            CleanupAll();
        }
    }
}
