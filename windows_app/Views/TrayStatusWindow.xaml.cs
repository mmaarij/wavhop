using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Text.Json;
using System.Windows;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Wavhop.Models;
using Wavhop.Services;

namespace Wavhop.Views;

public partial class TrayStatusWindow : Window
{
    private readonly SecureStorageService _storageService;
    private readonly ProvisioningClient _provisioningClient;
    private readonly GsmtcService _gsmtcService;
    private readonly MqttBridgeService _mqttBridge;
    private readonly Func<StoredDeviceProfile> _getProfile;
    private readonly Action<StoredDeviceProfile> _setProfile;
    private readonly Action _onExplicitExit;
    private readonly UpdateCheckerService _updateChecker = new();
    private static readonly HttpClient RelayHealthHttpClient = new() { Timeout = TimeSpan.FromSeconds(5) };
    private AvailableUpdate? _pendingUpdate;
    private bool _hasStoreUpdateAvailable;
    private bool _suppressStartupToggleEvent;
    private bool _isCheckingRelayHealth;
    private string? _lastRenderedArtworkBase64;

    public bool AllowExit { get; set; }

    public TrayStatusWindow(
        SecureStorageService storageService,
        ProvisioningClient provisioningClient,
        GsmtcService gsmtcService,
        MqttBridgeService mqttBridge,
        Func<StoredDeviceProfile> getProfile,
        Action<StoredDeviceProfile> setProfile,
        Action onExplicitExit)
    {
        InitializeComponent();

        _storageService = storageService;
        _provisioningClient = provisioningClient;
        _gsmtcService = gsmtcService;
        _mqttBridge = mqttBridge;
        _getProfile = getProfile;
        _setProfile = setProfile;
        _onExplicitExit = onExplicitExit;

        var profile = _getProfile();
        DeviceNameTextBox.Text = profile.DeviceName;

        _suppressStartupToggleEvent = true;
        StartWithWindowsCheckBox.IsChecked = StartupRegistryService.IsStartupEnabled();
        _suppressStartupToggleEvent = false;

        UpdateConnectionStatusBadge(_mqttBridge.CurrentStatus);
        UpdatePairedDevicesList(profile.PairedClients);

        _mqttBridge.ConnectionStatusChanged += OnConnectionStatusChanged;
        _mqttBridge.ClientSeen += OnClientSeen;
        _mqttBridge.ClientUnpaired += OnClientUnpaired;
        _gsmtcService.StateChanged += OnMediaStateChangedAsync;

        Loaded += async (_, _) =>
        {
            var initial = await _gsmtcService.GetCurrentStateAsync();
            UpdateMediaCard(initial);

            bool startupEnabled = await StartupRegistryService.IsStartupEnabledAsync();
            _suppressStartupToggleEvent = true;
            StartWithWindowsCheckBox.IsChecked = startupEnabled;
            _suppressStartupToggleEvent = false;

            UpdateButton.Content = $"{UpdateCheckerService.GetCurrentVersionDisplay().ToUpperInvariant()} • CHECK UPDATES";
            _ = CheckRelayHealthAsync();
            await CheckForUpdatesSilentlyAsync();
        };

        IsVisibleChanged += (_, _) =>
        {
            if (IsVisible)
            {
                _ = CheckRelayHealthAsync();
            }
        };
    }

    private string ResolveHealthEndpointUrl()
    {
        var apiUrl = _getProfile().ProvisioningApiUrl;
        if (Uri.TryCreate(apiUrl, UriKind.Absolute, out var uri) && !string.IsNullOrWhiteSpace(uri.Host))
        {
            return $"{uri.Scheme}://{uri.Authority}/health";
        }
        return "https://relay.wavhop.tech/health";
    }

    private async Task CheckRelayHealthAsync()
    {
        if (_isCheckingRelayHealth)
            return;

        _isCheckingRelayHealth = true;
        try
        {
            await Dispatcher.InvokeAsync(() =>
            {
                RelayStatusDot.Fill = new SolidColorBrush(System.Windows.Media.Color.FromRgb(250, 204, 21));
                RelayStatusText.Text = "CHECKING RELAY...";
                RelayStatusText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(163, 163, 163));
            });

            string healthUrl = ResolveHealthEndpointUrl();
            var sw = Stopwatch.StartNew();
            using var response = await RelayHealthHttpClient.GetAsync(healthUrl);
            sw.Stop();

            bool healthy = false;
            if (response.IsSuccessStatusCode)
            {
                string body = await response.Content.ReadAsStringAsync();
                using var doc = JsonDocument.Parse(body);
                if (doc.RootElement.TryGetProperty("status", out var statusProp))
                {
                    healthy = string.Equals(statusProp.GetString(), "ok", StringComparison.OrdinalIgnoreCase);
                }
            }

            long latencyMs = Math.Max(1, sw.ElapsedMilliseconds);
            await Dispatcher.InvokeAsync(() =>
            {
                if (healthy)
                {
                    RelayStatusDot.Fill = new SolidColorBrush(System.Windows.Media.Color.FromRgb(34, 197, 94));
                    RelayStatusText.Text = $"RELAY ONLINE · {latencyMs}ms";
                    RelayStatusText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(212, 212, 212));
                }
                else
                {
                    RelayStatusDot.Fill = new SolidColorBrush(System.Windows.Media.Color.FromRgb(248, 113, 113));
                    RelayStatusText.Text = "RELAY OFFLINE";
                    RelayStatusText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(248, 113, 113));
                }
            });
        }
        catch
        {
            await Dispatcher.InvokeAsync(() =>
            {
                RelayStatusDot.Fill = new SolidColorBrush(System.Windows.Media.Color.FromRgb(248, 113, 113));
                RelayStatusText.Text = "RELAY OFFLINE";
                RelayStatusText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(248, 113, 113));
            });
        }
        finally
        {
            _isCheckingRelayHealth = false;
        }
    }

    private void OnRelayStatusClicked(object sender, MouseButtonEventArgs e)
    {
        try
        {
            Process.Start(new ProcessStartInfo("https://wavhop.statuspage.me/") { UseShellExecute = true });
        }
        catch
        {
        }
    }

    private void OnClientSeen(string clientId, string clientName)
    {
        Dispatcher.InvokeAsync(() =>
        {
            var profile = _getProfile();
            profile.PairedClients ??= new List<PairedAndroidClient>();

            int existingIdx = profile.PairedClients.FindIndex(c =>
                string.Equals(c.ClientId, clientId, StringComparison.OrdinalIgnoreCase));

            var updatedEntry = new PairedAndroidClient
            {
                ClientId = clientId,
                ClientName = clientName,
                LastSeenUtcMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
            };

            if (existingIdx >= 0)
            {
                profile.PairedClients[existingIdx] = updatedEntry;
            }
            else
            {
                profile.PairedClients.Add(updatedEntry);
            }

            _storageService.Save(profile);
            _setProfile(profile);
            UpdatePairedDevicesList(profile.PairedClients);
        });
    }

    private void OnClientUnpaired(string clientId)
    {
        Dispatcher.InvokeAsync(() =>
        {
            var profile = _getProfile();
            if (profile.PairedClients == null) return;

            int removed = profile.PairedClients.RemoveAll(c =>
                string.Equals(c.ClientId, clientId, StringComparison.OrdinalIgnoreCase));
            if (removed > 0)
            {
                _storageService.Save(profile);
                _setProfile(profile);
                UpdatePairedDevicesList(profile.PairedClients);
            }
        });
    }

    private void UpdatePairedDevicesList(List<PairedAndroidClient>? clients)
    {
        var list = clients ?? new List<PairedAndroidClient>();
        int count = list.Count;

        PairedCountBadgeText.Text = count == 1 ? "1 PAIRED" : $"{count} PAIRED";
        if (count > 0)
        {
            PairedCountBadgeBorder.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(46, 36, 8));
            PairedCountBadgeBorder.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(82, 63, 14));
            PairedCountBadgeText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(250, 204, 21));
        }
        else
        {
            PairedCountBadgeBorder.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(26, 26, 26));
            PairedCountBadgeBorder.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(38, 38, 38));
            PairedCountBadgeText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(115, 115, 115));
        }

        PairedDevicesPanel.Children.Clear();
        NoPairedDevicesText.Visibility = count == 0 ? Visibility.Visible : Visibility.Collapsed;

        foreach (var client in list)
        {
            var pill = new System.Windows.Controls.Border
            {
                Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(26, 26, 26)),
                BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(42, 42, 42)),
                BorderThickness = new Thickness(1),
                CornerRadius = new CornerRadius(3),
                Padding = new Thickness(8, 3, 8, 3),
                Margin = new Thickness(0, 0, 6, 6),
                Child = new System.Windows.Controls.TextBlock
                {
                    Text = client.ClientName,
                    FontFamily = new System.Windows.Media.FontFamily("Consolas"),
                    FontSize = 11,
                    Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(229, 229, 229))
                }
            };
            PairedDevicesPanel.Children.Add(pill);
        }
    }

    private void OnConnectionStatusChanged(string status)
    {
        Dispatcher.InvokeAsync(() => UpdateConnectionStatusBadge(status));
    }

    private Task OnMediaStateChangedAsync(EncryptedStatePayloadV1 state)
    {
        Dispatcher.InvokeAsync(() => UpdateMediaCard(state));
        return Task.CompletedTask;
    }

    private void UpdateConnectionStatusBadge(string status)
    {
        StatusBadgeText.Text = status == "Connected" ? "Live" : status;
        var brush = status switch
        {
            "Connected" => new SolidColorBrush(System.Windows.Media.Color.FromRgb(34, 197, 94)),
            "Connecting..." or "Reconnecting..." => new SolidColorBrush(System.Windows.Media.Color.FromRgb(250, 204, 21)),
            "Auth Failed (Reset)" => new SolidColorBrush(System.Windows.Media.Color.FromRgb(248, 113, 113)),
            _ => new SolidColorBrush(System.Windows.Media.Color.FromRgb(115, 115, 115))
        };
        StatusBadgeText.Foreground = brush;
        StatusDot.Fill = brush;
    }

    private void UpdateMediaCard(EncryptedStatePayloadV1 state)
    {
        string volString = state.IsMuted ? "MUTED" : $"VOL {state.VolumePercent}%";
        NowPlayingMetaText.Text = volString;

        string appLabel = string.IsNullOrWhiteSpace(state.SourceApp) ? "WINDOWS" : state.SourceApp.ToUpperInvariant();
        SourceAppBadgeText.Text = appLabel;

        string statusUpper = (state.Status ?? "stopped").ToUpperInvariant();
        PlaybackVerdictText.Text = statusUpper;

        if (statusUpper == "PLAYING")
        {
            // Warm yellow badge styling (replaces red badge from reference screenshot)
            PlaybackVerdictBorder.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(46, 36, 8));
            PlaybackVerdictBorder.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(82, 63, 14));
            PlaybackVerdictText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(250, 204, 21));
        }
        else if (statusUpper == "PAUSED")
        {
            PlaybackVerdictBorder.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(28, 25, 18));
            PlaybackVerdictBorder.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(51, 43, 20));
            PlaybackVerdictText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(212, 175, 95));
        }
        else
        {
            PlaybackVerdictBorder.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(24, 24, 24));
            PlaybackVerdictBorder.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(38, 38, 38));
            PlaybackVerdictText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(115, 115, 115));
        }

        if (state.Status == "stopped" || string.IsNullOrWhiteSpace(state.Title))
        {
            NowPlayingTitleText.Text = "No Active Media";
            NowPlayingArtistText.Text = "Play audio or video in any app";
            AlbumArtImage.Source = null;
            _lastRenderedArtworkBase64 = null;
            return;
        }

        NowPlayingTitleText.Text = state.Title;
        NowPlayingArtistText.Text = string.IsNullOrWhiteSpace(state.Album)
            ? state.Artist
            : $"{state.Artist} - {state.Album}";

        if (state.ArtworkBase64 != _lastRenderedArtworkBase64)
        {
            _lastRenderedArtworkBase64 = state.ArtworkBase64;
            if (!string.IsNullOrWhiteSpace(state.ArtworkBase64))
            {
                try
                {
                    byte[] bytes = Convert.FromBase64String(state.ArtworkBase64);
                    using var ms = new MemoryStream(bytes);
                    var bmp = new BitmapImage();
                    bmp.BeginInit();
                    bmp.CacheOption = BitmapCacheOption.OnLoad;
                    bmp.StreamSource = ms;
                    bmp.EndInit();
                    bmp.Freeze();
                    AlbumArtImage.Source = bmp;
                }
                catch
                {
                    AlbumArtImage.Source = null;
                }
            }
            else
            {
                AlbumArtImage.Source = null;
            }
        }
    }

    private async void OnSaveDeviceNameClicked(object sender, RoutedEventArgs e)
    {
        string newName = DeviceNameTextBox.Text.Trim();
        if (string.IsNullOrWhiteSpace(newName))
        {
            newName = Environment.MachineName;
            DeviceNameTextBox.Text = newName;
        }

        var profile = _getProfile();
        profile.DeviceName = newName;
        _storageService.Save(profile);
        _setProfile(profile);

        await _gsmtcService.BroadcastCurrentStateAsync();
    }

    public async Task OpenPairPhoneModalAsync()
    {
        try
        {
            PairPhoneButton.IsEnabled = false;
            PairPhoneButton.Content = "PROVISIONING CREDENTIALS...";

            var profile = _getProfile();
            string editedName = DeviceNameTextBox.Text.Trim();
            if (!string.IsNullOrWhiteSpace(editedName))
            {
                profile.DeviceName = editedName;
            }

            bool wasPaired = profile.IsPaired;
            profile = await _provisioningClient.ProvisionAsync(profile);
            _storageService.Save(profile);
            _setProfile(profile);

            if (!wasPaired)
            {
                await _mqttBridge.ReconnectWithNewProfileAsync();
            }

            var modal = new QrPairingModal(profile.ToQrPayload(), _mqttBridge)
            {
                Owner = IsVisible ? this : null
            };
            modal.ShowDialog();
        }
        catch (Exception ex)
        {
            System.Windows.MessageBox.Show(
                this,
                $"Could not generate pairing QR code: {ex.Message}",
                "wavhop Pairing Error",
                MessageBoxButton.OK,
                MessageBoxImage.Warning);
        }
        finally
        {
            PairPhoneButton.IsEnabled = true;
            PairPhoneButton.Content = "PAIR ANDROID PHONE (QR)";
        }
    }

    private async void OnPairPhoneClicked(object sender, RoutedEventArgs e)
    {
        await OpenPairPhoneModalAsync();
    }

    private async void OnResetUnpairClicked(object sender, RoutedEventArgs e)
    {
        try
        {
            ResetUnpairButton.IsEnabled = false;
            ResetUnpairButton.Content = "UNPAIRING...";

            // Notify all paired Android devices over E2EE MQTT before wiping local keys
            await _mqttBridge.PublishUnpairAndDisconnectAsync();

            var current = _getProfile();
            _storageService.ResetProfile(current.DeviceName, current.ProvisioningApiUrl, current.BrokerUrl);
            var fresh = _storageService.LoadOrCreateDefault();
            _setProfile(fresh);
            UpdatePairedDevicesList(fresh.PairedClients);

            await _mqttBridge.ReconnectWithNewProfileAsync();
        }
        finally
        {
            ResetUnpairButton.IsEnabled = true;
            ResetUnpairButton.Content = "RESET / UNPAIR";
        }
    }

    private async void OnStartupToggled(object sender, RoutedEventArgs e)
    {
        if (_suppressStartupToggleEvent)
            return;

        bool desired = StartWithWindowsCheckBox.IsChecked == true;
        var result = await StartupRegistryService.SetStartupEnabledAsync(desired);

        if (desired && result == StartupToggleResult.DisabledByUser)
        {
            _suppressStartupToggleEvent = true;
            StartWithWindowsCheckBox.IsChecked = false;
            _suppressStartupToggleEvent = false;

            var openSettings = System.Windows.MessageBox.Show(
                this,
                "Windows startup for wavhop was previously disabled in Windows Settings or Task Manager. Open Windows Startup Apps settings to re-enable it?",
                "Start with Windows",
                MessageBoxButton.YesNo,
                MessageBoxImage.Information);

            if (openSettings == MessageBoxResult.Yes)
            {
                StorePackagingService.OpenWindowsStartupSettings();
            }
        }
        else if (desired && result == StartupToggleResult.DisabledByPolicy)
        {
            _suppressStartupToggleEvent = true;
            StartWithWindowsCheckBox.IsChecked = false;
            _suppressStartupToggleEvent = false;

            System.Windows.MessageBox.Show(
                this,
                "Startup apps are currently disabled by your Windows administrator policy.",
                "Start with Windows",
                MessageBoxButton.OK,
                MessageBoxImage.Information);
        }
    }

    public void ApplyBackgroundUpdateStatus(AvailableUpdate? githubUpdate, bool storeUpdateAvailable)
    {
        if (storeUpdateAvailable && StorePackagingService.IsRunningAsMsixPackage)
        {
            _hasStoreUpdateAvailable = true;
            HighlightUpdateAvailableButton("UPDATE IN STORE");
        }
        else if (githubUpdate != null && !StorePackagingService.IsRunningAsMsixPackage)
        {
            _pendingUpdate = githubUpdate;
            HighlightUpdateAvailableButton($"UPDATE TO {githubUpdate.TagName.ToUpperInvariant()}");
        }
    }

    private void HighlightUpdateAvailableButton(string label)
    {
        UpdateButton.Content = label;
        UpdateButton.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(46, 36, 8));
        UpdateButton.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(82, 63, 14));
        UpdateButton.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(250, 204, 21));
    }

    public async Task CheckForUpdatesSilentlyAsync()
    {
        if (StorePackagingService.IsRunningAsMsixPackage)
        {
            try
            {
                IntPtr hwnd = new WindowInteropHelper(this).Handle;
                bool? hasUpdate = await StorePackagingService.CheckForStoreUpdateAsync(hwnd);
                if (hasUpdate == true)
                {
                    _hasStoreUpdateAvailable = true;
                    HighlightUpdateAvailableButton("UPDATE IN STORE");
                }
            }
            catch
            {
                // Ignore offline/Store errors during silent startup check
            }
            return;
        }

        try
        {
            var update = await _updateChecker.CheckForUpdateAsync();
            if (update != null)
            {
                _pendingUpdate = update;
                HighlightUpdateAvailableButton($"UPDATE TO {update.TagName.ToUpperInvariant()}");
            }
        }
        catch
        {
            // Ignore offline/rate-limit errors during silent startup check
        }
    }

    private async void OnUpdateButtonClicked(object sender, RoutedEventArgs e)
    {
        if (StorePackagingService.IsRunningAsMsixPackage)
        {
            if (_hasStoreUpdateAvailable)
            {
                StorePackagingService.OpenStoreProductPage();
                return;
            }

            try
            {
                UpdateButton.IsEnabled = false;
                UpdateButton.Content = "CHECKING STORE...";
                IntPtr hwnd = new WindowInteropHelper(this).Handle;
                bool? hasUpdate = await StorePackagingService.CheckForStoreUpdateAsync(hwnd);

                if (hasUpdate == true)
                {
                    _hasStoreUpdateAvailable = true;
                    HighlightUpdateAvailableButton("UPDATE IN STORE");
                    StorePackagingService.OpenStoreProductPage();
                }
                else if (hasUpdate == false)
                {
                    UpdateButton.Content = $"{UpdateCheckerService.GetCurrentVersionDisplay().ToUpperInvariant()} • UP TO DATE";
                }
                else
                {
                    UpdateButton.Content = $"{UpdateCheckerService.GetCurrentVersionDisplay().ToUpperInvariant()} • CHECK FAILED";
                }
            }
            finally
            {
                UpdateButton.IsEnabled = true;
            }
            return;
        }

        try
        {
            UpdateButton.IsEnabled = false;

            if (_pendingUpdate == null)
            {
                UpdateButton.Content = "CHECKING...";
                var found = await _updateChecker.CheckForUpdateAsync();
                if (found == null)
                {
                    UpdateButton.Content = $"{UpdateCheckerService.GetCurrentVersionDisplay().ToUpperInvariant()} • UP TO DATE";
                    return;
                }
                _pendingUpdate = found;
            }

            var targetUpdate = _pendingUpdate;
            UpdateButton.Content = $"DOWNLOADING {targetUpdate.TagName.ToUpperInvariant()}...";
            var progress = new Progress<int>(pct =>
            {
                UpdateButton.Content = $"DOWNLOADING {pct}%";
            });

            await _updateChecker.DownloadAndApplyUpdateAsync(
                targetUpdate,
                () =>
                {
                    AllowExit = true;
                    _onExplicitExit();
                },
                progress);
        }
        catch (Exception ex)
        {
            System.Windows.MessageBox.Show(
                this,
                $"Update failed: {ex.Message}",
                "wavhop Auto-Updater",
                MessageBoxButton.OK,
                MessageBoxImage.Warning);
            UpdateButton.Content = $"{UpdateCheckerService.GetCurrentVersionDisplay().ToUpperInvariant()} • CHECK UPDATES";
        }
        finally
        {
            UpdateButton.IsEnabled = true;
        }
    }

    private void OnTitleBarMouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    private void OnMinimizeClicked(object sender, RoutedEventArgs e)
    {
        WindowState = WindowState.Minimized;
    }

    private void OnCloseToTrayClicked(object sender, RoutedEventArgs e)
    {
        Hide();
    }

    private void OnQuitClicked(object sender, RoutedEventArgs e)
    {
        AllowExit = true;
        _onExplicitExit();
    }

    private void OnWindowClosing(object? sender, CancelEventArgs e)
    {
        if (!AllowExit)
        {
            e.Cancel = true;
            Hide();
        }
    }
}
