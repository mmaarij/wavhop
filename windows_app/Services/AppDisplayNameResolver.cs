using System.Collections.Concurrent;
using System.IO;
using System.Runtime.InteropServices;

namespace Wavhop.Services;

/// <summary>
/// Resolves Windows SMTC SourceAppUserModelId values (such as Mozilla's CityHash64 AUMID
/// "308046B0AF4A39CB", reverse-DNS IDs like "com.limusic.desktop", or UWP package family IDs)
/// into clean, human-readable application names using Windows Shell AppsFolder plus smart fallbacks.
/// </summary>
public static class AppDisplayNameResolver
{
    private static readonly ConcurrentDictionary<string, string> DisplayNameCache =
        new(StringComparer.OrdinalIgnoreCase);

    private static readonly HashSet<string> ReverseDnsLeadingSegments = new(StringComparer.OrdinalIgnoreCase)
    {
        "com", "org", "net", "io", "app", "dev", "me", "co", "gov", "edu",
        "squirrel", "electron", "tauri", "desktop"
    };

    private static readonly HashSet<string> ReverseDnsTrailingSegments = new(StringComparer.OrdinalIgnoreCase)
    {
        "desktop", "app", "client", "player", "media", "music", "exe", "bin", "win", "windows", "x64", "x86"
    };

    public static string Resolve(string? aumid)
    {
        if (string.IsNullOrWhiteSpace(aumid))
            return "Windows Media";

        string key = aumid.Trim();
        return DisplayNameCache.GetOrAdd(key, ResolveUncached);
    }

    private static string ResolveUncached(string aumid)
    {
        // 1. Ask Windows Shell AppsFolder directly for the exact installed Start Menu / UWP display name
        string? shellName = TryResolveViaAppsFolder(aumid);
        if (!string.IsNullOrWhiteSpace(shellName))
        {
            return shellName.Trim();
        }

        // If the AUMID contains a suffix like ";PrivateBrowsingAUMID", also try the base AUMID
        int semiIdx = aumid.IndexOf(';');
        if (semiIdx > 0)
        {
            string? baseShellName = TryResolveViaAppsFolder(aumid[..semiIdx]);
            if (!string.IsNullOrWhiteSpace(baseShellName))
            {
                return baseShellName.Trim();
            }
        }

        // 2. Fallback formatting for portable / uninstalled / synthetic AUMIDs
        return FormatFallbackName(aumid);
    }

    public static string FormatFallbackName(string aumid)
    {
        if (string.IsNullOrWhiteSpace(aumid))
            return "Windows Media";

        string trimmed = aumid.Trim();
        string lower = trimmed.ToLowerInvariant();

        // Well-known Mozilla Firefox AUMID CityHash64 values
        if (lower.StartsWith("308046b0af4a39cb") || lower.StartsWith("e7cf176e110c211b"))
            return "Firefox";
        if (lower.StartsWith("6f193ccc56814779"))
            return "Firefox Nightly";
        if (lower.StartsWith("f0dc299d809b9700"))
            return "Firefox Developer Edition";

        if (lower.Contains("spotify")) return "Spotify";
        if (lower.Contains("chrome")) return "Google Chrome";
        if (lower.Contains("msedge") || lower.Contains("microsoftedge")) return "Microsoft Edge";
        if (lower.Contains("firefox") || lower.Contains("mozilla")) return "Firefox";
        if (lower.Contains("brave")) return "Brave";
        if (lower.Contains("opera")) return "Opera";
        if (lower.Contains("vivaldi")) return "Vivaldi";
        if (lower.Contains("vlc")) return "VLC";
        if (lower.Contains("zune") || lower.Contains("mediaplayer")) return "Windows Media Player";
        if (lower.Contains("itunes") || lower.Contains("applemusic")) return "Apple Music";
        if (lower.Contains("tidal")) return "TIDAL";
        if (lower.Contains("foobar2000")) return "foobar2000";

        // Strip trailing ";..." modifier if present
        int semiIdx = trimmed.IndexOf(';');
        if (semiIdx > 0)
        {
            trimmed = trimmed[..semiIdx];
        }

        // UWP PackageFamilyName!AppId format -> prefer AppId if descriptive, else Package name
        int bangIdx = trimmed.IndexOf('!');
        if (bangIdx > 0)
        {
            string appPart = trimmed[(bangIdx + 1)..].Trim();
            if (!string.IsNullOrWhiteSpace(appPart) &&
                !string.Equals(appPart, "App", StringComparison.OrdinalIgnoreCase))
            {
                trimmed = appPart;
            }
            else
            {
                string pkgPart = trimmed[..bangIdx];
                int underscoreIdx = pkgPart.IndexOf('_');
                trimmed = underscoreIdx > 0 ? pkgPart[..underscoreIdx] : pkgPart;
            }
        }

        // Strip directory path & ".exe" only (never treat ".desktop" as a file extension)
        if (trimmed.Contains('\\') || trimmed.Contains('/'))
        {
            trimmed = Path.GetFileName(trimmed);
        }
        if (trimmed.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
        {
            trimmed = trimmed[..^4];
        }

        // Reverse-DNS identifiers like "com.limusic.desktop" or "com.squirrel.Discord.Discord"
        if (trimmed.Contains('.'))
        {
            var parts = trimmed.Split('.', StringSplitOptions.RemoveEmptyEntries);
            int start = 0;
            while (start < parts.Length - 1 && ReverseDnsLeadingSegments.Contains(parts[start]))
            {
                start++;
            }

            int end = parts.Length - 1;
            while (end > start && ReverseDnsTrailingSegments.Contains(parts[end]))
            {
                end--;
            }

            // Pick the remaining meaningful app segment (preferring the last remaining token if multi-part)
            string candidate = parts[end];
            if (!string.IsNullOrWhiteSpace(candidate))
            {
                return candidate;
            }
        }

        return string.IsNullOrWhiteSpace(trimmed) ? "Windows Media" : trimmed;
    }

    private static string? TryResolveViaAppsFolder(string aumid)
    {
        IShellItem? item = null;
        try
        {
            Guid shellItemGuid = typeof(IShellItem).GUID;
            int hr = SHCreateItemFromParsingName(
                $@"shell:AppsFolder\{aumid}",
                IntPtr.Zero,
                ref shellItemGuid,
                out item);

            if (hr != 0 || item == null)
                return null;

            const uint SIGDN_NORMALDISPLAY = 0x00000000;
            hr = item.GetDisplayName(SIGDN_NORMALDISPLAY, out string? displayName);
            if (hr == 0 && !string.IsNullOrWhiteSpace(displayName))
                return displayName;

            return null;
        }
        catch
        {
            return null;
        }
        finally
        {
            if (item != null)
            {
                try
                {
                    Marshal.FinalReleaseComObject(item);
                }
                catch
                {
                }
            }
        }
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, PreserveSig = true)]
    private static extern int SHCreateItemFromParsingName(
        string pszPath,
        IntPtr pbc,
        [In] ref Guid riid,
        [MarshalAs(UnmanagedType.Interface)] out IShellItem? ppv);

    [ComImport]
    [InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    [Guid("43826d1e-e718-42ee-bc55-a1e261c37bfe")]
    private interface IShellItem
    {
        void BindToHandler(IntPtr pbc, [In] ref Guid bhid, [In] ref Guid riid, out IntPtr ppv);
        void GetParent(out IShellItem ppsi);

        [PreserveSig]
        int GetDisplayName(uint sigdnName, [MarshalAs(UnmanagedType.LPWStr)] out string? ppszName);

        void GetAttributes(uint sfgaoMask, out uint psfgaoAttribs);
        void Compare(IShellItem psi, uint hint, out int piOrder);
    }
}
