using System.IO;
using System.Text.Json;
using Windows.Foundation;
using Windows.Graphics.Imaging;
using Windows.Media.Control;
using Windows.Storage.Streams;
using Wavhop.Models;
using Wavhop.Services;

namespace Wavhop;

public sealed class GsmtcService : IDisposable
{
    private readonly AudioVolumeController _volumeController;
    private readonly Func<string> _deviceNameProvider;
    private readonly SemaphoreSlim _sessionLock = new(1, 1);
    private readonly List<GlobalSystemMediaTransportControlsSession> _monitoredSessions = new();
    private GlobalSystemMediaTransportControlsSessionManager? _sessionManager;
    private GlobalSystemMediaTransportControlsSession? _activeSession;
    private System.Threading.Timer? _playingHeartbeatTimer;
    private string _cachedTrackKey = string.Empty;
    private string? _cachedArtworkBase64;
    private long _lastBroadcastPositionMs;
    private long _lastBroadcastDurationMs;
    private DateTimeOffset _lastBroadcastTimestamp = DateTimeOffset.MinValue;
    private readonly object _volumeDebounceLock = new();
    private CancellationTokenSource? _volumeBroadcastDebounceCts;
    private bool _disposed;

    public event Func<EncryptedStatePayloadV1, Task>? StateChanged;

    public GsmtcService(AudioVolumeController volumeController, Func<string>? deviceNameProvider = null)
    {
        _volumeController = volumeController;
        _deviceNameProvider = deviceNameProvider ?? (() => Environment.MachineName);
        _volumeController.VolumeOrMuteChanged += OnVolumeOrMuteChanged;
    }

    public async Task InitializeAsync()
    {
        _sessionManager = await GlobalSystemMediaTransportControlsSessionManager.RequestAsync();
        _sessionManager.CurrentSessionChanged += OnCurrentSessionChanged;
        _sessionManager.SessionsChanged += OnSessionsChanged;

        await RefreshSessionsAndSelectBestAsync();

        // Lightweight 7-second heartbeat while media is playing to keep Android seek bar in sync
        _playingHeartbeatTimer = new System.Threading.Timer(
            async _ => await OnHeartbeatTickAsync(),
            null,
            TimeSpan.FromSeconds(7),
            TimeSpan.FromSeconds(7));
    }

    private async Task OnHeartbeatTickAsync()
    {
        if (_disposed)
            return;

        try
        {
            await _sessionLock.WaitAsync();
            var session = _activeSession;
            _sessionLock.Release();

            if (session == null)
                return;

            var playbackInfo = session.GetPlaybackInfo();
            if (playbackInfo?.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing)
            {
                await BroadcastCurrentStateAsync(forceRefreshThumbnail: false);
            }
        }
        catch
        {
            // Ignore transient WinRT read errors on heartbeat tick
        }
    }

    private async void OnCurrentSessionChanged(
        GlobalSystemMediaTransportControlsSessionManager sender,
        CurrentSessionChangedEventArgs args)
    {
        await RefreshSessionsAndSelectBestAsync();
    }

    private async void OnSessionsChanged(
        GlobalSystemMediaTransportControlsSessionManager sender,
        SessionsChangedEventArgs args)
    {
        await RefreshSessionsAndSelectBestAsync();
    }

    private void OnVolumeOrMuteChanged(int newVolume, bool isMuted)
    {
        // Short trailing debounce so dragging Windows' local volume slider stays responsive without flooding MQTT
        ScheduleDebouncedVolumeBroadcast(80);
    }

    private void ScheduleDebouncedVolumeBroadcast(int delayMs)
    {
        if (_disposed)
            return;

        CancellationToken token;
        lock (_volumeDebounceLock)
        {
            if (_disposed)
                return;

            _volumeBroadcastDebounceCts?.Cancel();
            _volumeBroadcastDebounceCts?.Dispose();
            _volumeBroadcastDebounceCts = new CancellationTokenSource();
            token = _volumeBroadcastDebounceCts.Token;
        }

        _ = Task.Run(async () =>
        {
            try
            {
                await Task.Delay(delayMs, token);
                if (!token.IsCancellationRequested && !_disposed)
                {
                    await BroadcastCurrentStateAsync();
                }
            }
            catch (OperationCanceledException)
            {
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[GsmtcService] Debounced volume broadcast warning: {ex.Message}");
            }
        });
    }

    /// <summary>
    /// Prioritizes any session currently in the 'Playing' state across all open media apps.
    /// Falls back to Windows' GetCurrentSession() or the first available session if none are actively playing.
    /// </summary>
    private async Task RefreshSessionsAndSelectBestAsync()
    {
        await _sessionLock.WaitAsync();
        try
        {
            foreach (var oldSession in _monitoredSessions)
            {
                try
                {
                    oldSession.MediaPropertiesChanged -= OnMediaPropertiesChanged;
                    oldSession.PlaybackInfoChanged -= OnAnySessionPlaybackInfoChanged;
                    oldSession.TimelinePropertiesChanged -= OnTimelinePropertiesChanged;
                }
                catch
                {
                }
            }
            _monitoredSessions.Clear();
            _activeSession = null;

            if (_sessionManager == null)
                return;

            var allSessions = _sessionManager.GetSessions();
            if (allSessions != null)
            {
                foreach (var s in allSessions)
                {
                    if (s == null) continue;
                    _monitoredSessions.Add(s);
                    s.PlaybackInfoChanged += OnAnySessionPlaybackInfoChanged;
                }
            }

            _activeSession = SelectPrioritizedSessionLocked();

            if (_activeSession != null)
            {
                _activeSession.MediaPropertiesChanged += OnMediaPropertiesChanged;
                _activeSession.TimelinePropertiesChanged += OnTimelinePropertiesChanged;
            }
        }
        finally
        {
            _sessionLock.Release();
        }

        await BroadcastCurrentStateAsync();
    }

    private GlobalSystemMediaTransportControlsSession? SelectPrioritizedSessionLocked()
    {
        if (_sessionManager == null)
            return null;

        var defaultCurrent = _sessionManager.GetCurrentSession();

        // 1. If default current session is Playing, prefer it immediately
        if (defaultCurrent != null && IsSessionPlaying(defaultCurrent))
        {
            return defaultCurrent;
        }

        // 2. Otherwise search all open sessions for one that is actively Playing
        foreach (var candidate in _monitoredSessions)
        {
            if (IsSessionPlaying(candidate))
            {
                return candidate;
            }
        }

        // 3. Fall back to defaultCurrent or first monitored session
        return defaultCurrent ?? _monitoredSessions.FirstOrDefault();
    }

    private static bool IsSessionPlaying(GlobalSystemMediaTransportControlsSession session)
    {
        try
        {
            return session.GetPlaybackInfo()?.PlaybackStatus ==
                   GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
        }
        catch
        {
            return false;
        }
    }

    private async void OnAnySessionPlaybackInfoChanged(
        GlobalSystemMediaTransportControlsSession sender,
        PlaybackInfoChangedEventArgs args)
    {
        bool switchedActiveSession = false;

        await _sessionLock.WaitAsync();
        try
        {
            var best = SelectPrioritizedSessionLocked();
            if (!ReferenceEquals(best, _activeSession))
            {
                if (_activeSession != null)
                {
                    try
                    {
                        _activeSession.MediaPropertiesChanged -= OnMediaPropertiesChanged;
                        _activeSession.TimelinePropertiesChanged -= OnTimelinePropertiesChanged;
                    }
                    catch
                    {
                    }
                }

                _activeSession = best;
                if (_activeSession != null)
                {
                    _activeSession.MediaPropertiesChanged += OnMediaPropertiesChanged;
                    _activeSession.TimelinePropertiesChanged += OnTimelinePropertiesChanged;
                }
                switchedActiveSession = true;
            }
        }
        finally
        {
            _sessionLock.Release();
        }

        await BroadcastCurrentStateAsync(forceRefreshThumbnail: switchedActiveSession);
    }

    private async void OnMediaPropertiesChanged(
        GlobalSystemMediaTransportControlsSession sender,
        MediaPropertiesChangedEventArgs args)
    {
        await BroadcastCurrentStateAsync(forceRefreshThumbnail: true);
    }

    private async void OnTimelinePropertiesChanged(
        GlobalSystemMediaTransportControlsSession sender,
        TimelinePropertiesChangedEventArgs args)
    {
        try
        {
            var timeline = sender.GetTimelineProperties();
            var playbackInfo = sender.GetPlaybackInfo();
            var status = MapPlaybackStatus(playbackInfo?.PlaybackStatus);
            var (posMs, durMs) = CalculateTimelineMs(timeline, status);

            long expectedPosMs = _lastBroadcastPositionMs;
            if (status == "playing" && _lastBroadcastTimestamp > DateTimeOffset.MinValue)
            {
                expectedPosMs += (long)(DateTimeOffset.UtcNow - _lastBroadcastTimestamp).TotalMilliseconds;
            }

            bool durationChanged = Math.Abs(durMs - _lastBroadcastDurationMs) > 500;
            bool positionJumped = Math.Abs(posMs - expectedPosMs) > 2000;

            if (durationChanged || positionJumped)
            {
                await BroadcastCurrentStateAsync();
            }
        }
        catch
        {
        }
    }

    public async Task<EncryptedStatePayloadV1> GetCurrentStateAsync(bool forceRefreshThumbnail = false)
    {
        var (currentVolume, isMuted) = _volumeController.GetMasterVolumeState();
        string deviceName = _deviceNameProvider();

        await _sessionLock.WaitAsync();
        GlobalSystemMediaTransportControlsSession? session = _activeSession;
        _sessionLock.Release();

        if (session == null)
        {
            _cachedTrackKey = string.Empty;
            _cachedArtworkBase64 = null;
            return new EncryptedStatePayloadV1
            {
                Version = 1,
                TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                DeviceName = deviceName,
                SourceApp = string.Empty,
                Status = "stopped",
                Title = string.Empty,
                Artist = string.Empty,
                Album = string.Empty,
                PositionMs = 0,
                DurationMs = 0,
                VolumePercent = currentVolume,
                IsMuted = isMuted,
                CanSeek = false,
                CanNext = false,
                CanPrevious = false,
                ArtworkBase64 = null
            };
        }

        try
        {
            var playbackInfo = session.GetPlaybackInfo();
            var status = MapPlaybackStatus(playbackInfo?.PlaybackStatus);
            var controls = playbackInfo?.Controls;
            var timeline = session.GetTimelineProperties();
            var (positionMs, durationMs) = CalculateTimelineMs(timeline, status);
            string sourceApp = FormatSourceAppName(session.SourceAppUserModelId);

            _lastBroadcastPositionMs = positionMs;
            _lastBroadcastDurationMs = durationMs;
            _lastBroadcastTimestamp = DateTimeOffset.UtcNow;

            string title = string.Empty;
            string artist = string.Empty;
            string album = string.Empty;
            IRandomAccessStreamReference? thumbnailRef = null;

            try
            {
                var mediaProps = await session.TryGetMediaPropertiesAsync();
                if (mediaProps != null)
                {
                    title = mediaProps.Title ?? string.Empty;
                    artist = mediaProps.Artist ?? string.Empty;
                    album = mediaProps.AlbumTitle ?? string.Empty;
                    thumbnailRef = mediaProps.Thumbnail;
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[GsmtcService] Warning reading media properties: {ex.Message}");
            }

            string trackKey = $"{title}|{artist}|{album}";
            if (forceRefreshThumbnail || trackKey != _cachedTrackKey || (_cachedArtworkBase64 == null && thumbnailRef != null))
            {
                _cachedTrackKey = trackKey;
                _cachedArtworkBase64 = await ExtractThumbnailBase64Async(thumbnailRef);
            }

            bool canSeek = (controls?.IsPlaybackPositionEnabled ?? true) && durationMs > 0;

            return new EncryptedStatePayloadV1
            {
                Version = 1,
                TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                DeviceName = deviceName,
                SourceApp = sourceApp,
                Status = status,
                Title = string.IsNullOrWhiteSpace(title) ? "Unknown Track" : title,
                Artist = string.IsNullOrWhiteSpace(artist) ? sourceApp : artist,
                Album = album,
                PositionMs = positionMs,
                DurationMs = durationMs,
                VolumePercent = currentVolume,
                IsMuted = isMuted,
                CanSeek = canSeek,
                CanNext = controls?.IsNextEnabled ?? true,
                CanPrevious = controls?.IsPreviousEnabled ?? true,
                ArtworkBase64 = _cachedArtworkBase64
            };
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[GsmtcService] Failed to query session state: {ex.Message}");
            return new EncryptedStatePayloadV1
            {
                Version = 1,
                TimestampMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                DeviceName = deviceName,
                SourceApp = string.Empty,
                Status = "stopped",
                Title = string.Empty,
                Artist = string.Empty,
                Album = string.Empty,
                PositionMs = 0,
                DurationMs = 0,
                VolumePercent = currentVolume,
                IsMuted = isMuted,
                CanSeek = false,
                CanNext = false,
                CanPrevious = false,
                ArtworkBase64 = null
            };
        }
    }

    private static string FormatSourceAppName(string? aumid) =>
        AppDisplayNameResolver.Resolve(aumid);

    private static async Task<string?> ExtractThumbnailBase64Async(IRandomAccessStreamReference? thumbnailRef)
    {
        if (thumbnailRef == null)
            return null;

        try
        {
            using IRandomAccessStreamWithContentType inputStream = await thumbnailRef.OpenReadAsync();
            if (inputStream == null || inputStream.Size == 0)
                return null;

            var decoder = await BitmapDecoder.CreateAsync(inputStream);
            uint origWidth = decoder.PixelWidth;
            uint origHeight = decoder.PixelHeight;
            if (origWidth == 0 || origHeight == 0)
                return null;

            const uint maxDimension = 300;
            uint targetWidth = origWidth;
            uint targetHeight = origHeight;

            if (origWidth > maxDimension || origHeight > maxDimension)
            {
                if (origWidth >= origHeight)
                {
                    targetWidth = maxDimension;
                    targetHeight = Math.Max(1u, (uint)Math.Round(origHeight * (maxDimension / (double)origWidth)));
                }
                else
                {
                    targetHeight = maxDimension;
                    targetWidth = Math.Max(1u, (uint)Math.Round(origWidth * (maxDimension / (double)origHeight)));
                }
            }

            var transform = new BitmapTransform
            {
                ScaledWidth = targetWidth,
                ScaledHeight = targetHeight,
                InterpolationMode = BitmapInterpolationMode.Linear
            };

            using var softwareBitmap = await decoder.GetSoftwareBitmapAsync(
                BitmapPixelFormat.Bgra8,
                BitmapAlphaMode.Premultiplied,
                transform,
                ExifOrientationMode.RespectExifOrientation,
                ColorManagementMode.DoNotColorManage);

            using var outputStream = new InMemoryRandomAccessStream();
            var propertySet = new BitmapPropertySet
            {
                { "ImageQuality", new BitmapTypedValue(0.8f, PropertyType.Single) }
            };

            var encoder = await BitmapEncoder.CreateAsync(BitmapEncoder.JpegEncoderId, outputStream, propertySet);
            encoder.SetSoftwareBitmap(softwareBitmap);
            await encoder.FlushAsync();

            using var netStream = outputStream.AsStreamForRead();
            using var ms = new MemoryStream();
            await netStream.CopyToAsync(ms);
            return Convert.ToBase64String(ms.ToArray());
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[GsmtcService] Thumbnail extraction warning: {ex.Message}");
            return null;
        }
    }

    public async Task BroadcastCurrentStateAsync(bool forceRefreshThumbnail = false)
    {
        var payload = await GetCurrentStateAsync(forceRefreshThumbnail);
        if (StateChanged != null)
        {
            await StateChanged.Invoke(payload);
        }
    }

    public async Task ExecuteControlAsync(EncryptedControlPayloadV1 control)
    {
        if (control == null || string.IsNullOrWhiteSpace(control.Action))
            return;

        string action = control.Action.Trim().ToLowerInvariant();
        Console.WriteLine($"[GsmtcService] Executing remote v1 control action: '{action}'");

        switch (action)
        {
            case "set_volume":
                if (control.VolumePercent.HasValue)
                {
                    // Apply immediately to Core Audio for instant live auditory feedback on every tap/hold step,
                    // then send a single trailing state confirmation once rapid presses settle.
                    _volumeController.SetMasterVolumePercentage(control.VolumePercent.Value);
                    ScheduleDebouncedVolumeBroadcast(150);
                }
                return;

            case "mute_toggle":
                _volumeController.ToggleMute();
                await BroadcastCurrentStateAsync();
                return;
        }

        await _sessionLock.WaitAsync();
        var session = _activeSession ?? _sessionManager?.GetCurrentSession();
        _sessionLock.Release();

        if (session == null)
        {
            Console.WriteLine("[GsmtcService] No active media session to handle transport action.");
            await BroadcastCurrentStateAsync();
            return;
        }

        try
        {
            switch (action)
            {
                case "play":
                    await session.TryPlayAsync();
                    break;
                case "pause":
                    await session.TryPauseAsync();
                    break;
                case "toggle":
                    await session.TryTogglePlayPauseAsync();
                    break;
                case "next":
                    await session.TrySkipNextAsync();
                    break;
                case "previous":
                    await session.TrySkipPreviousAsync();
                    break;
                case "seek":
                    if (control.SeekPositionMs.HasValue && control.SeekPositionMs.Value >= 0)
                    {
                        var timeline = session.GetTimelineProperties();
                        TimeSpan startOffset = timeline?.StartTime ?? TimeSpan.Zero;
                        long targetTicks = (startOffset + TimeSpan.FromMilliseconds(control.SeekPositionMs.Value)).Ticks;
                        await session.TryChangePlaybackPositionAsync(targetTicks);

                        // Wait briefly until SMTC reflects the seek (fast players finish in ~60ms;
                        // browsers like YouTube Music can take ~180-240ms to update TimelineProperties).
                        for (int attempt = 0; attempt < 5; attempt++)
                        {
                            await Task.Delay(60);
                            var updatedTimeline = session.GetTimelineProperties();
                            var updatedInfo = session.GetPlaybackInfo();
                            var updatedStatus = MapPlaybackStatus(updatedInfo?.PlaybackStatus);
                            var (updatedPosMs, _) = CalculateTimelineMs(updatedTimeline, updatedStatus);
                            if (Math.Abs(updatedPosMs - control.SeekPositionMs.Value) <= 3000)
                                break;
                        }
                    }
                    break;
                default:
                    Console.WriteLine($"[GsmtcService] Unrecognized v1 control action: {action}");
                    break;
            }
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[GsmtcService] Error executing transport action '{action}': {ex.Message}");
        }

        await BroadcastCurrentStateAsync();
    }

    private static (long PositionMs, long DurationMs) CalculateTimelineMs(
        GlobalSystemMediaTransportControlsSessionTimelineProperties? timeline,
        string status)
    {
        if (timeline == null)
            return (0L, 0L);

        long durationMs = Math.Max(0L, (long)(timeline.EndTime - timeline.StartTime).TotalMilliseconds);
        if (durationMs <= 0)
            return (0L, 0L);

        TimeSpan pos = timeline.Position - timeline.StartTime;
        if (status == "playing" && timeline.LastUpdatedTime > DateTimeOffset.MinValue)
        {
            TimeSpan elapsed = DateTimeOffset.UtcNow - timeline.LastUpdatedTime;
            if (elapsed > TimeSpan.Zero && elapsed < TimeSpan.FromHours(12))
            {
                pos += elapsed;
            }
        }

        long positionMs = Math.Clamp((long)pos.TotalMilliseconds, 0L, durationMs);
        return (positionMs, durationMs);
    }

    private static string MapPlaybackStatus(GlobalSystemMediaTransportControlsSessionPlaybackStatus? status)
    {
        return status switch
        {
            GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing => "playing",
            GlobalSystemMediaTransportControlsSessionPlaybackStatus.Paused => "paused",
            GlobalSystemMediaTransportControlsSessionPlaybackStatus.Opened => "paused",
            GlobalSystemMediaTransportControlsSessionPlaybackStatus.Changing => "paused",
            GlobalSystemMediaTransportControlsSessionPlaybackStatus.Stopped => "stopped",
            GlobalSystemMediaTransportControlsSessionPlaybackStatus.Closed => "stopped",
            _ => "stopped"
        };
    }

    public void Dispose()
    {
        if (_disposed) return;
        _disposed = true;

        _playingHeartbeatTimer?.Dispose();
        _playingHeartbeatTimer = null;
        lock (_volumeDebounceLock)
        {
            _volumeBroadcastDebounceCts?.Cancel();
            _volumeBroadcastDebounceCts?.Dispose();
            _volumeBroadcastDebounceCts = null;
        }
        _volumeController.VolumeOrMuteChanged -= OnVolumeOrMuteChanged;

        foreach (var s in _monitoredSessions)
        {
            try
            {
                s.MediaPropertiesChanged -= OnMediaPropertiesChanged;
                s.PlaybackInfoChanged -= OnAnySessionPlaybackInfoChanged;
                s.TimelinePropertiesChanged -= OnTimelinePropertiesChanged;
            }
            catch
            {
            }
        }
        _monitoredSessions.Clear();
        _activeSession = null;

        if (_sessionManager != null)
        {
            _sessionManager.CurrentSessionChanged -= OnCurrentSessionChanged;
            _sessionManager.SessionsChanged -= OnSessionsChanged;
            _sessionManager = null;
        }

        _sessionLock.Dispose();
    }
}
