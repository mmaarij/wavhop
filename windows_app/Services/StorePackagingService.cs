using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using Windows.ApplicationModel;
using Windows.ApplicationModel.Activation;
using Windows.Services.Store;
using WinRT.Interop;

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
    private const uint RestartNoCrash = 0x1;
    private const uint RestartNoHang = 0x2;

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

    /// <summary>
    /// Queries Microsoft Store directly via WinRT StoreContext for pending package updates.
    /// Returns true if an update is available, false if up to date, or null if the check failed.
    /// </summary>
    public static async Task<bool?> CheckForStoreUpdateAsync(IntPtr windowHandle)
    {
        if (!IsRunningAsMsixPackage)
            return false;

        try
        {
            var context = StoreContext.GetDefault();
            if (windowHandle != IntPtr.Zero)
            {
                InitializeWithWindow.Initialize(context, windowHandle);
            }

            var updates = await context.GetAppAndOptionalStorePackageUpdatesAsync();
            return updates != null && updates.Count > 0;
        }
        catch
        {
            return null;
        }
    }

    /// <summary>
    /// Registers wavhop with Windows Restart Manager so that when the Microsoft Store
    /// (or an MSIX/OS patch) closes wavhop to apply an update, Windows automatically
    /// relaunches the updated app minimized in the System Tray.
    /// </summary>
    public static void RegisterForRestartAfterUpdate()
    {
        try
        {
            // Omit RESTART_NO_PATCH (0x4) and RESTART_NO_REBOOT (0x8) so Store/MSIX updates relaunch cleanly
            RegisterApplicationRestart("--minimized", RestartNoCrash | RestartNoHang);
        }
        catch
        {
        }
    }

    public static void UnregisterForRestart()
    {
        try
        {
            UnregisterApplicationRestart();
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

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern int RegisterApplicationRestart(string? pwzCommandLine, uint dwFlags);

    [DllImport("kernel32.dll")]
    private static extern int UnregisterApplicationRestart();
}
