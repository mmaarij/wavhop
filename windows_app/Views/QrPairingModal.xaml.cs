using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Media.Imaging;
using QRCoder;
using Wavhop.Models;

namespace Wavhop.Views;

public partial class QrPairingModal : Window
{
    public QrPairingModal(QrPairingPayloadV1 payload)
    {
        InitializeComponent();
        DeviceNameText.Text = payload.DeviceName;
        DeviceIdsText.Text = $"User: {payload.UserId}  •  Device: {payload.DeviceId}";
        RenderQrCode(payload);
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

    private void OnCloseClicked(object sender, RoutedEventArgs e)
    {
        Close();
    }
}
