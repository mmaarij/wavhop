using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using QRCoder;
using Wavhop.Models;

namespace Wavhop.Views;

public partial class QrPairingModal : Window
{
    private readonly MqttBridgeService? _mqttBridge;
    private bool _closingFromPairing;

    public QrPairingModal(QrPairingPayloadV1 payload, MqttBridgeService? mqttBridge = null)
    {
        InitializeComponent();
        _mqttBridge = mqttBridge;

        DeviceNameText.Text = payload.DeviceName;
        DeviceIdsText.Text = $"User: {payload.UserId}  |  Device: {payload.DeviceId}";
        RenderQrCode(payload);

        if (_mqttBridge != null)
        {
            _mqttBridge.PairingConfirmed += OnPairingConfirmed;
            Closed += (_, _) => _mqttBridge.PairingConfirmed -= OnPairingConfirmed;
        }
    }

    private void OnPairingConfirmed()
    {
        Dispatcher.InvokeAsync(async () =>
        {
            if (_closingFromPairing)
                return;

            _closingFromPairing = true;
            PairingStatusBadgeText.Text = "PAIRED!";
            PairingStatusBadgeText.Foreground = new SolidColorBrush(System.Windows.Media.Color.FromRgb(34, 197, 94));
            PairingStatusBadgeBorder.Background = new SolidColorBrush(System.Windows.Media.Color.FromRgb(10, 38, 22));
            PairingStatusBadgeBorder.BorderBrush = new SolidColorBrush(System.Windows.Media.Color.FromRgb(22, 101, 52));

            await Task.Delay(500);
            if (IsLoaded)
            {
                Close();
            }
        });
    }

    private void RenderQrCode(QrPairingPayloadV1 payload)
    {
        string qrJson = JsonSerializer.Serialize(payload);
        using var qrGenerator = new QRCodeGenerator();
        using QRCodeData qrCodeData = qrGenerator.CreateQrCode(qrJson, QRCodeGenerator.ECCLevel.M);
        using var pngQr = new PngByteQRCode(qrCodeData);
        byte[] pngBytes = pngQr.GetGraphic(12);

        using var ms = new MemoryStream(pngBytes);
        var bitmap = new BitmapImage();
        bitmap.BeginInit();
        bitmap.CacheOption = BitmapCacheOption.OnLoad;
        bitmap.StreamSource = ms;
        bitmap.EndInit();
        bitmap.Freeze();

        QrImage.Source = bitmap;
    }

    private void OnTitleBarMouseLeftButtonDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ButtonState == MouseButtonState.Pressed)
        {
            DragMove();
        }
    }

    private void OnCloseClicked(object sender, RoutedEventArgs e)
    {
        Close();
    }
}
