using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using Windows.ApplicationModel;
using Windows.ApplicationModel.Activation;

namespace Wavhop.Services;

/// <summary>
/// Detects whether wavhop is running inside a Microsoft Store MSIX package and provides
/// Store-compliant helpers (Store update deep-link and StartupTask activation detection).
/// </summary>
public static class StorePackagingService
{
    public const string StoreProductId = "9NDJK790N1DQ";
    public const string StoreDeepLinkUri = $"ms-windows-store://pdp/?productid={StoreProductId}";
    public const string StoreWebUrl = $"https://apps.microsoft.com/detail/{StoreProductId}";
    public const string StartupTaskId = "WavhopStartupTask";

    private const int AppModelErrorNoPackage = 15700;
    private const int ErrorInsufficientBuffer = 122;

    private static readonly Lazy<bool> IsPackagedLazy = new(DetectMsixPackage);

    public static bool IsRunningAsMsixPackage => IsPackagedLazy.Value;

    public static bool IsLaunchedByStartupTask()
    {
        if (!IsRunningAsMsixPackage)
            return false;

        try
        {
            var args = AppInstance.GetActivatedEventArgs();
            return args?.Kind == ActivationKind.StartupTask;
        }
        catch
        {
            return false;
        }
    }

    public static void OpenStoreProductPage()
    {
        try
        {
            Process.Start(new ProcessStartInfo(StoreDeepLinkUri) { UseShellExecute = true });
        }
        catch
        {
            try
            {
                Process.Start(new ProcessStartInfo(StoreWebUrl) { UseShellExecute = true });
            }
            catch
            {
            }
        }
    }

    public static void OpenWindowsStartupSettings()
    {
        try
        {
            Process.Start(new ProcessStartInfo("ms-settings:startupapps") { UseShellExecute = true });
        }
        catch
        {
        }
    }

    private static bool DetectMsixPackage()
    {
        try
        {
            int length = 0;
            int result = GetCurrentPackageFullName(ref length, null);
            return result != AppModelErrorNoPackage && (result == ErrorInsufficientBuffer || result == 0);
        }
        catch
        {
            return false;
        }
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = false)]
    private static extern int GetCurrentPackageFullName(ref int packageFullNameLength, StringBuilder? packageFullName);
}
