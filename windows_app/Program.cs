using Wavhop.Services;

namespace Wavhop;

public static class Program
{
    [STAThread]
    public static void Main(string[] args)
    {
        if (args.Contains("--install-startup", StringComparer.OrdinalIgnoreCase))
        {
            StartupRegistryService.SetStartupEnabled(true);
            return;
        }

        if (args.Contains("--uninstall-startup", StringComparer.OrdinalIgnoreCase))
        {
            StartupRegistryService.SetStartupEnabled(false);
            return;
        }

        using var mutex = new Mutex(true, "Global\\WavhopSingleInstance", out bool createdNew);
        if (!createdNew)
        {
            return;
        }

        var app = new App();
        app.InitializeComponent();
        app.Run();
    }
}
