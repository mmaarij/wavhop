using Wavhop.Services;
using Xunit;

namespace Wavhop.Tests;

public sealed class AppDisplayNameResolverTests
{
    [Theory]
    [InlineData("308046B0AF4A39CB", "Firefox")]
    [InlineData("308046B0AF4A39CB;PrivateBrowsingAUMID", "Firefox")]
    [InlineData("E7CF176E110C211B", "Firefox")]
    [InlineData("6F193CCC56814779", "Firefox Nightly")]
    [InlineData("com.limusic.desktop", "limusic")]
    [InlineData("com.squirrel.Discord.Discord", "Discord")]
    [InlineData("Chrome", "Google Chrome")]
    [InlineData("SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify", "Spotify")]
    [InlineData(@"C:\Program Files\VideoLAN\VLC\vlc.exe", "VLC")]
    [InlineData("mpv.exe", "mpv")]
    public void FormatFallbackName_ProducesCleanHumanReadableNames(string aumid, string expected)
    {
        string actual = AppDisplayNameResolver.FormatFallbackName(aumid);
        Assert.Equal(expected, actual);
    }

    [Fact]
    public void Resolve_UsesWindowsAppsFolderOrFallback_ForFirefoxAndLimusic()
    {
        Assert.Equal("Firefox", AppDisplayNameResolver.Resolve("308046B0AF4A39CB"));
        Assert.Equal("limusic", AppDisplayNameResolver.Resolve("com.limusic.desktop"), ignoreCase: true);
    }
}
