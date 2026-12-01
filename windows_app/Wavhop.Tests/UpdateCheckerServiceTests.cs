using Wavhop.Services;
using Xunit;

namespace Wavhop.Tests;

public class UpdateCheckerServiceTests
{
    [Fact]
    public void ParseLatestReleaseJson_ReturnsUpdate_WhenGitHubReleaseIsNewer()
    {
        const string sampleReleaseJson = """
        {
          "tag_name": "v1.0.12",
          "body": "Performance improvements and bug fixes.",
          "assets": [
            {
              "name": "Wavhop-android.apk",
              "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-android.apk"
            },
            {
              "name": "Wavhop-win-x64.exe",
              "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-win-x64.exe"
            }
          ]
        }
        """;

        var update = UpdateCheckerService.ParseLatestReleaseJson(sampleReleaseJson, new Version(1, 0, 5));

        Assert.NotNull(update);
        Assert.Equal("v1.0.12", update.TagName);
        Assert.Equal(new Version(1, 0, 12), update.Version);
        Assert.Equal("Wavhop-win-x64.exe", update.AssetName);
        Assert.Equal("https://github.com/mmaarij/wavhop/releases/download/v1.0.12/Wavhop-win-x64.exe", update.DownloadUrl);
    }

    [Fact]
    public void ParseLatestReleaseJson_ReturnsNull_WhenAlreadyUpToDate()
    {
        const string sampleReleaseJson = """
        {
          "tag_name": "v1.0.5",
          "assets": [
            {
              "name": "Wavhop-win-x64.exe",
              "browser_download_url": "https://github.com/mmaarij/wavhop/releases/download/v1.0.5/Wavhop-win-x64.exe"
            }
          ]
        }
        """;

        var updateSame = UpdateCheckerService.ParseLatestReleaseJson(sampleReleaseJson, new Version(1, 0, 5));
        var updateOlder = UpdateCheckerService.ParseLatestReleaseJson(sampleReleaseJson, new Version(1, 0, 9));

        Assert.Null(updateSame);
        Assert.Null(updateOlder);
    }
}
