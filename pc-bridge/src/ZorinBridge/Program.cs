namespace ZorinBridge;

internal static class Program
{
    [STAThread]
    private static int Main(string[] args)
    {
        if (args.Length >= 2 && args[0] == "--selftest") return SelfTest.RunToFile(args[1]);

        using var single = new Mutex(true, @"Local\ZorinBridge.SingleInstance", out var first);
        if (!first)
        {
            MessageBox.Show("ZorinBridge is already open. Look for its window in the taskbar.", "ZorinBridge");
            return 0;
        }
        ApplicationConfiguration.Initialize();
        // last safety net: any unexpected error shows a plain message instead of the .NET crash dialog
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
        Application.ThreadException += (_, e) =>
            MessageBox.Show("Something went wrong:\n\n" + e.Exception.Message + "\n\nZorinBridge keeps running. Please try again.",
                "ZorinBridge", MessageBoxButtons.OK, MessageBoxIcon.Warning);
        TaskScheduler.UnobservedTaskException += (_, e) => e.SetObserved();
        Application.Run(new App());
        return 0;
    }
}
