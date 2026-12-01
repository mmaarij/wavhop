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

        bool startMinimized = e.Args.Any(a =>
            a.Equals("--minimized", StringComparison.OrdinalIgnoreCase) ||
            a.Equals("--background", StringComparison.OrdinalIgnoreCase));

        if (!startMinimized)
        {
            ShowStatusWindow();
        }
    }

    private void InitializeSystemTrayIcon()
    {
        var contextMenu = new ContextMenuStrip();
        contextMenu.Items.Add("Open Wavhop Status", null, (_, _) => ShowStatusWindow());
        contextMenu.Items.Add("Pair Android Phone...", null, async (_, _) =>
        {
            ShowStatusWindow();
            if (_statusWindow != null)
            {
                await _statusWindow.OpenPairPhoneModalAsync();
            }
        });
        contextMenu.Items.Add(new ToolStripSeparator());
        contextMenu.Items.Add("Quit Wavhop", null, (_, _) => ShutdownApplication());

        _notifyIcon = new NotifyIcon
        {
            Icon = CreateTrayIcon(),
            Text = "Wavhop — Cross-Device Media Bridge",
            Visible = true,
            ContextMenuStrip = contextMenu
        };
        _notifyIcon.DoubleClick += (_, _) => ShowStatusWindow();
    }

    private static Icon CreateTrayIcon()
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.Clear(Color.Transparent);
            using var bgBrush = new SolidBrush(Color.FromArgb(10, 10, 10));
            using var accentPen = new Pen(Color.FromArgb(234, 179, 8), 2.5f);
            g.FillEllipse(bgBrush, 2, 2, 28, 28);
            g.DrawEllipse(accentPen, 3, 3, 26, 26);
            using var playBrush = new SolidBrush(Color.FromArgb(250, 204, 21));
            var triangle = new[]
            {
                new System.Drawing.Point(13, 10),
                new System.Drawing.Point(13, 22),
                new System.Drawing.Point(23, 16)
            };
            g.FillPolygon(playBrush, triangle);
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
