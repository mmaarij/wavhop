using System.Diagnostics;
using Microsoft.Win32;
using Windows.ApplicationModel;

namespace Wavhop.Services;

public enum StartupToggleResult
{
    Enabled,
    Disabled,
    DisabledByUser,
    DisabledByPolicy,
    Failed
}

public static class StartupRegistryService
{
    private const string StartupRegistryKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string StartupValueName = "Wavhop";

    public static async Task<bool> IsStartupEnabledAsync()
    {
        if (StorePackagingService.IsRunningAsMsixPackage)
        {
            try
            {
                var task = await StartupTask.GetAsync(StorePackagingService.StartupTaskId);
                return task.State is StartupTaskState.Enabled or StartupTaskState.EnabledByPolicy;
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[StartupTask] Failed to query MSIX startup state: {ex.Message}");
                return false;
            }
        }

        return IsStartupEnabled();
    }

    public static async Task<StartupToggleResult> SetStartupEnabledAsync(bool enabled)
    {
        if (StorePackagingService.IsRunningAsMsixPackage)
        {
            try
            {
                var task = await StartupTask.GetAsync(StorePackagingService.StartupTaskId);
                if (enabled)
                {
                    var state = await task.RequestEnableAsync();
                    return state switch
                    {
                        StartupTaskState.Enabled or StartupTaskState.EnabledByPolicy => StartupToggleResult.Enabled,
                        StartupTaskState.DisabledByUser => StartupToggleResult.DisabledByUser,
                        StartupTaskState.DisabledByPolicy => StartupToggleResult.DisabledByPolicy,
                        _ => StartupToggleResult.Disabled
                    };
                }
                else
                {
                    task.Disable();
                    return StartupToggleResult.Disabled;
                }
            }
            catch (Exception ex)
            {
                Console.Error.WriteLine($"[StartupTask] Failed to update MSIX startup state: {ex.Message}");
                return StartupToggleResult.Failed;
            }
        }

        SetStartupEnabled(enabled);
        return enabled ? StartupToggleResult.Enabled : StartupToggleResult.Disabled;
    }

    public static bool IsStartupEnabled()
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(StartupRegistryKey, writable: false);
            return key?.GetValue(StartupValueName) is string val && !string.IsNullOrWhiteSpace(val);
        }
        catch
        {
            return false;
        }
    }

    public static void SetStartupEnabled(bool enabled)
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(StartupRegistryKey, writable: true);
            if (key == null)
                return;

            if (enabled)
            {
                string exePath = Environment.ProcessPath
                    ?? Process.GetCurrentProcess().MainModule?.FileName
                    ?? throw new InvalidOperationException("Cannot determine executable path.");

                key.SetValue(StartupValueName, $"\"{exePath}\" --minimized");
            }
            else
            {
                key.DeleteValue(StartupValueName, throwOnMissingValue: false);
            }
        }
        catch (Exception ex)
        {
            Console.Error.WriteLine($"[StartupRegistry] Failed to update startup registry: {ex.Message}");
        }
    }
}
