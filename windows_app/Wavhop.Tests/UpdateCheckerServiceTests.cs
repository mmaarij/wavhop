using Wavhop.Services;
using Xunit;

namespace Wavhop.Tests;

public class UpdateCheckerServiceTests
{
    private const string SampleReleaseJson = """
    {
      "tag_name": "v1.0.12",
      "body": "Performance improvements and bug fixes.",
      "assets": [
        {
          "name": "Wavhop-android.apk",
          "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-android.apk"
        },
        {
          "name": "Wavhop-Setup-win-x64.exe",
          "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-Setup-win-x64.exe"
        },
        {
          "name": "Wavhop-win-x64.exe",
          "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-win-x64.exe"
        }
      ]
    }
    """;

    [Fact]
    public void ParseLatestReleaseJson_PrefersInstallerAsset_WhenInstalled()
    {
        var update = UpdateCheckerService.ParseLatestReleaseJson(
            SampleReleaseJson,
            new Version(1, 0, 5),
            preferInstaller: true);

        Assert.NotNull(update);
        Assert.Equal("v1.0.12", update.TagName);
        Assert.Equal(new Version(1, 0, 12), update.Version);
        Assert.True(update.IsInstaller);
        Assert.Equal("Wavhop-Setup-win-x64.exe", update.AssetName);
        Assert.Equal("https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-Setup-win-x64.exe", update.DownloadUrl);
    }

    [Fact]
    public void ParseLatestReleaseJson_PrefersPortableExe_WhenRunningPortable()
    {
        var update = UpdateCheckerService.ParseLatestReleaseJson(
            SampleReleaseJson,
            new Version(1, 0, 5),
            preferInstaller: false);

        Assert.NotNull(update);
        Assert.False(update.IsInstaller);
        Assert.Equal("Wavhop-win-x64.exe", update.AssetName);
    }

    [Fact]
    public void ParseLatestReleaseJson_ReturnsNull_WhenAlreadyUpToDate()
    {
        var updateSame = UpdateCheckerService.ParseLatestReleaseJson(SampleReleaseJson, new Version(1, 0, 12));
        var updateOlder = UpdateCheckerService.ParseLatestReleaseJson(SampleReleaseJson, new Version(1, 0, 15));

        Assert.Null(updateSame);
        Assert.Null(updateOlder);
    }
}
