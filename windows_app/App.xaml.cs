using System.Drawing;
using System.Windows;
using System.Windows.Forms;
using Wavhop.Models;
using Wavhop.Services;
using Wavhop.Views;

namespace Wavhop;

public partial class App : System.Windows.Application
{
    private NotifyIcon? _notifyIcon;
    private SecureStorageService? _storageService;
    private ProvisioningClient? _provisioningClient;
    private AudioVolumeController? _volumeController;
    private GsmtcService? _gsmtcService;
    private MqttBridgeService? _mqttBridge;
    private StoredDeviceProfile _currentProfile = new();
    private TrayStatusWindow? _statusWindow;

    protected override async void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        _storageService = new SecureStorageService();
        _currentProfile = _storageService.LoadOrCreateDefault();
        _provisioningClient = new ProvisioningClient();

        _volumeController = new AudioVolumeController();
        _gsmtcService = new GsmtcService(_volumeController, () => _currentProfile.DeviceName);
        await _gsmtcService.InitializeAsync();

        _mqttBridge = new MqttBridgeService(() => _currentProfile, _gsmtcService);
        _ = _mqttBridge.StartAsync();

        InitializeSystemTrayIcon();

        _statusWindow = new TrayStatusWindow(
            _storageService,
            _provisioningClient,
            _gsmtcService,
            _mqttBridge,
            () => _currentProfile,
            updated => _currentProfile = updated,
            ShutdownApplication);

        bool startMinimized =
            e.Args.Any(a =>
                a.Equals("--minimized", StringComparison.OrdinalIgnoreCase) ||
                a.Equals("--background", StringComparison.OrdinalIgnoreCase)) ||
            StorePackagingService.IsLaunchedByStartupTask();

        if (!startMinimized)
        {
            ShowStatusWindow();
        }
    }

    private void InitializeSystemTrayIcon()
    {
        var contextMenu = new ContextMenuStrip();
        contextMenu.Items.Add("Open wavhop Status", null, (_, _) => ShowStatusWindow());
        contextMenu.Items.Add("Pair Android Phone...", null, async (_, _) =>
        {
            ShowStatusWindow();
            if (_statusWindow != null)
            {
                await _statusWindow.OpenPairPhoneModalAsync();
            }
        });
        contextMenu.Items.Add(new ToolStripSeparator());
        contextMenu.Items.Add("Quit wavhop", null, (_, _) => ShutdownApplication());

        _notifyIcon = new NotifyIcon
        {
            Icon = CreateTrayIcon(),
            Text = "wavhop",
            Visible = true,
            ContextMenuStrip = contextMenu
        };
        _notifyIcon.DoubleClick += (_, _) => ShowStatusWindow();
    }

    private static Icon CreateTrayIcon()
    {
        try
        {
            var streamInfo = System.Windows.Application.GetResourceStream(
                new Uri("pack://application:,,,/Assets/icon.ico", UriKind.Absolute));
            if (streamInfo?.Stream != null)
            {
                using var stream = streamInfo.Stream;
                return new Icon(stream);
            }
        }
        catch
        {
            // Fall back to extracted executable icon or generated fallback
        }

        try
        {
            string? exePath = Environment.ProcessPath;
            if (!string.IsNullOrWhiteSpace(exePath))
            {
                var extracted = Icon.ExtractAssociatedIcon(exePath);
                if (extracted != null)
                    return extracted;
            }
        }
        catch
        {
        }

        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.Clear(Color.Transparent);
            using var bgBrush = new SolidBrush(Color.FromArgb(10, 10, 10));
            using var accentPen = new Pen(Color.FromArgb(234, 179, 8), 2.5f);
            g.FillEllipse(bgBrush, 2, 2, 28, 28);
            g.DrawEllipse(accentPen, 3, 3, 26, 26);
        }
        return Icon.FromHandle(bmp.GetHicon());
    }

    private void ShowStatusWindow()
    {
        if (_statusWindow == null)
            return;

        if (!_statusWindow.IsVisible)
        {
            _statusWindow.Show();
        }
        if (_statusWindow.WindowState == WindowState.Minimized)
        {
            _statusWindow.WindowState = WindowState.Normal;
        }
        _statusWindow.Activate();
    }

    protected override void OnSessionEnding(SessionEndingCancelEventArgs e)
    {
        base.OnSessionEnding(e);
        try
        {
            _mqttBridge?.PublishOfflineAndDisconnectAsync().GetAwaiter().GetResult();
        }
        catch
        {
        }
    }

    private async void ShutdownApplication()
    {
        if (_notifyIcon != null)
        {
            _notifyIcon.Visible = false;
            _notifyIcon.Dispose();
            _notifyIcon = null;
        }

        if (_mqttBridge != null)
        {
            await _mqttBridge.DisposeAsync();
            _mqttBridge = null;
        }

        _gsmtcService?.Dispose();
        _volumeController?.Dispose();

        if (_statusWindow != null)
        {
            _statusWindow.AllowExit = true;
            _statusWindow.Close();
        }

        Shutdown();
    }
}
