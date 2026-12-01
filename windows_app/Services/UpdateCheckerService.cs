using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Reflection;
using System.Text.Json;

namespace Wavhop.Services;

public sealed record AvailableUpdate(
    string TagName,
    Version Version,
    string DownloadUrl,
    string AssetName,
    bool IsInstaller,
    string ReleaseNotes);

/// <summary>
/// Checks GitHub Releases (`mmaarij/wavhop`) for newer builds, downloads either the
/// Inno Setup installer (`Wavhop-Setup-win-x64.exe`) for silent upgrade (keeping Windows
/// Apps & Features version in sync) or the portable binary (`Wavhop-win-x64.exe`), and
/// applies the update cleanly.
/// </summary>
public sealed class UpdateCheckerService
{
    private readonly HttpClient _httpClient;
    private readonly string _githubRepo;

    public UpdateCheckerService(HttpClient? httpClient = null, string? githubRepo = null)
    {
        _githubRepo = string.IsNullOrWhiteSpace(githubRepo)
            ? (Environment.GetEnvironmentVariable("WAVHOP_GITHUB_REPO") ?? "mmaarij/wavhop")
            : githubRepo.Trim();

        _httpClient = httpClient ?? new HttpClient
        {
            Timeout = TimeSpan.FromSeconds(45)
        };
        if (!_httpClient.DefaultRequestHeaders.UserAgent.Any())
        {
            _httpClient.DefaultRequestHeaders.UserAgent.ParseAdd($"Wavhop-Updater/{GetCurrentVersion()}");
        }
    }

    public static Version GetCurrentVersion()
    {
        var v = Assembly.GetExecutingAssembly().GetName().Version;
        if (v == null)
            return new Version(1, 0, 0);
        return new Version(v.Major, Math.Max(0, v.Minor), Math.Max(0, v.Build));
    }

    public static string GetCurrentVersionDisplay() => $"v{GetCurrentVersion()}";

    public static bool IsRunningFromInstalledLocation()
    {
        string? exePath = Environment.ProcessPath;
        if (string.IsNullOrWhiteSpace(exePath))
            return false;

        string? dir = Path.GetDirectoryName(exePath);
        if (string.IsNullOrWhiteSpace(dir))
            return false;

        return File.Exists(Path.Combine(dir, "unins000.exe"));
    }

    public async Task<AvailableUpdate?> CheckForUpdateAsync(CancellationToken cancellationToken = default)
    {
        string apiUrl = $"https://api.github.com/repos/{_githubRepo}/releases/latest";
        using var request = new HttpRequestMessage(HttpMethod.Get, apiUrl);
        request.Headers.Accept.ParseAdd("application/vnd.github+json");

        using var response = await _httpClient.SendAsync(request, cancellationToken);
        if (!response.IsSuccessStatusCode)
            return null;

        string json = await response.Content.ReadAsStringAsync(cancellationToken);
        return ParseLatestReleaseJson(json, GetCurrentVersion(), preferInstaller: IsRunningFromInstalledLocation());
    }

    /// <summary>
    /// Parses a GitHub Releases API JSON payload and returns an AvailableUpdate if the
    /// release version is strictly newer than <paramref name="currentVersion"/>.
    /// Prefers `Wavhop-Setup-win-x64.exe` when <paramref name="preferInstaller"/> is true,
    /// otherwise prefers portable `Wavhop-win-x64.exe`.
    /// </summary>
    public static AvailableUpdate? ParseLatestReleaseJson(
        string releaseJson,
        Version currentVersion,
        bool preferInstaller = true)
    {
        if (string.IsNullOrWhiteSpace(releaseJson))
            return null;

        using var doc = JsonDocument.Parse(releaseJson);
        var root = doc.RootElement;

        if (!root.TryGetProperty("tag_name", out var tagProp))
            return null;

        string tagName = tagProp.GetString()?.Trim() ?? string.Empty;
        if (!TryParseReleaseVersion(tagName, out var latestVersion))
            return null;

        var normalizedCurrent = new Version(
            currentVersion.Major,
            Math.Max(0, currentVersion.Minor),
            Math.Max(0, currentVersion.Build));

        if (latestVersion <= normalizedCurrent)
            return null;

        if (!root.TryGetProperty("assets", out var assetsProp) || assetsProp.ValueKind != JsonValueKind.Array)
            return null;

        (string Name, string Url)? installerAsset = null;
        (string Name, string Url)? portableAsset = null;

        foreach (var asset in assetsProp.EnumerateArray())
        {
            string name = asset.TryGetProperty("name", out var n) ? (n.GetString() ?? string.Empty) : string.Empty;
            string url = asset.TryGetProperty("browser_download_url", out var u) ? (u.GetString() ?? string.Empty) : string.Empty;

            if (!name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) || string.IsNullOrWhiteSpace(url))
                continue;

            if (name.Contains("setup", StringComparison.OrdinalIgnoreCase) ||
                name.Contains("installer", StringComparison.OrdinalIgnoreCase))
            {
                installerAsset = (name, url);
            }
            else
            {
                portableAsset = (name, url);
            }
        }

        (string Name, string Url)? chosen;
        bool isInstaller;

        if (preferInstaller && installerAsset.HasValue)
        {
            chosen = installerAsset;
            isInstaller = true;
        }
        else if (portableAsset.HasValue)
        {
            chosen = portableAsset;
            isInstaller = false;
        }
        else if (installerAsset.HasValue)
        {
            chosen = installerAsset;
            isInstaller = true;
        }
        else
        {
            return null;
        }

        string body = root.TryGetProperty("body", out var bodyProp) ? (bodyProp.GetString() ?? string.Empty) : string.Empty;
        return new AvailableUpdate(tagName, latestVersion, chosen.Value.Url, chosen.Value.Name, isInstaller, body);
    }

    public static bool TryParseReleaseVersion(string tagName, out Version version)
    {
        version = new Version(0, 0, 0);
        if (string.IsNullOrWhiteSpace(tagName))
            return false;

        string cleaned = tagName.Trim().TrimStart('v', 'V');
        int dashIdx = cleaned.IndexOf('-');
        if (dashIdx > 0)
        {
            cleaned = cleaned[..dashIdx];
        }

        if (!Version.TryParse(cleaned, out var parsed) || parsed == null)
            return false;

        version = new Version(parsed.Major, Math.Max(0, parsed.Minor), Math.Max(0, parsed.Build));
        return true;
    }

    public async Task DownloadAndApplyUpdateAsync(
        AvailableUpdate update,
        Action shutdownApp,
        IProgress<int>? progress = null,
        CancellationToken cancellationToken = default)
    {
        string tempFilePath = Path.Combine(Path.GetTempPath(), $"Wavhop-update-{update.Version}-{update.AssetName}");

        using (var response = await _httpClient.GetAsync(update.DownloadUrl, HttpCompletionOption.ResponseHeadersRead, cancellationToken))
        {
            response.EnsureSuccessStatusCode();
            long? totalBytes = response.Content.Headers.ContentLength;

            await using var contentStream = await response.Content.ReadAsStreamAsync(cancellationToken);
            await using var fileStream = new FileStream(tempFilePath, FileMode.Create, FileAccess.Write, FileShare.None, 81920, true);

            byte[] buffer = new byte[81920];
            long totalRead = 0;
            int bytesRead;
            while ((bytesRead = await contentStream.ReadAsync(buffer, cancellationToken)) > 0)
            {
                await fileStream.WriteAsync(buffer.AsMemory(0, bytesRead), cancellationToken);
                totalRead += bytesRead;
                if (totalBytes.HasValue && totalBytes.Value > 0)
                {
                    int pct = (int)Math.Clamp((totalRead * 100L) / totalBytes.Value, 0, 100);
                    progress?.Report(pct);
                }
            }
        }

        // Verify downloaded file starts with Windows PE 'MZ' magic bytes
        byte[] header = new byte[2];
        await using (var verifyStream = File.OpenRead(tempFilePath))
        {
            if (await verifyStream.ReadAsync(header, cancellationToken) < 2 || header[0] != 0x4D || header[1] != 0x5A)
            {
                File.Delete(tempFilePath);
                throw new InvalidDataException("Downloaded update file is not a valid Windows executable.");
            }
        }

        if (update.IsInstaller)
        {
            // Run the Inno Setup installer silently; it cleanly updates %LOCALAPPDATA%\Programs\Wavhop,
            // updates Add/Remove Programs version metadata, keeps DPAPI credentials, and relaunches Wavhop.
            Process.Start(new ProcessStartInfo
            {
                FileName = tempFilePath,
                Arguments = "/VERYSILENT /SUPPRESSMSGBOXES /NORESTART /SP-",
                UseShellExecute = true
            });

            shutdownApp();
            return;
        }

        // Portable fallback: wait for current PID exit, swap Wavhop.exe in place, and relaunch
        string currentExePath = Environment.ProcessPath
            ?? Process.GetCurrentProcess().MainModule?.FileName
            ?? throw new InvalidOperationException("Cannot determine running executable path.");

        if (!currentExePath.EndsWith(".exe", StringComparison.OrdinalIgnoreCase) ||
            Path.GetFileName(currentExePath).Equals("dotnet.exe", StringComparison.OrdinalIgnoreCase))
        {
            throw new InvalidOperationException("In-place auto-update is only supported when running the packaged Wavhop.exe binary.");
        }

        string swapScriptPath = Path.Combine(Path.GetTempPath(), $"wavhop-apply-update-{Guid.NewGuid():N}.cmd");
        int currentPid = Environment.ProcessId;
        string scriptContent = $"""
@echo off
setlocal
:waitloop
tasklist /FI "PID eq {currentPid}" 2>NUL | find /I "{currentPid}" >NUL
if not errorlevel 1 (
    timeout /t 1 /nobreak >NUL
    goto waitloop
)
move /Y "{tempFilePath}" "{currentExePath}" >NUL
start "" "{currentExePath}"
del "%~f0"
""";

        await File.WriteAllTextAsync(swapScriptPath, scriptContent, cancellationToken);

        Process.Start(new ProcessStartInfo
        {
            FileName = "cmd.exe",
            Arguments = $"/c \"{swapScriptPath}\"",
            CreateNoWindow = true,
            UseShellExecute = false,
            WindowStyle = ProcessWindowStyle.Hidden
        });

        shutdownApp();
    }
}
