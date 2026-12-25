using Microsoft.UI.Xaml;

namespace ImageResize;

public partial class App : Application
{
    private Window? _window;

    public App()
    {
        InitializeComponent();
        UnhandledException += (_, e) => LogCrash(e.Exception);
    }

    /// <summary>把未处理异常写入 LocalAppData，避免依赖开发机路径；写入失败不掩盖原始异常。</summary>
    private static void LogCrash(Exception exception)
    {
        try
        {
            AppendLog("crash.log", $"Unhandled: {exception.Message}", exception);
        }
        catch
        {
            // 日志写入失败时忽略，保留原始未处理异常
        }
    }

    /// <summary>把已由界面友好化处理的异常详情写入 LocalAppData，便于排查问题。</summary>
    internal static void LogError(string context, Exception exception)
    {
        try
        {
            AppendLog("error.log", $"{context}: {exception.Message}", exception);
        }
        catch
        {
            // 日志写入失败时忽略，不影响界面反馈
        }
    }

    private static void AppendLog(string fileName, string summary, Exception exception)
    {
        var dir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "ImageResize");
        Directory.CreateDirectory(dir);
        var logPath = Path.Combine(dir, fileName);
        // 简单大小上限，避免长期使用无限增长
        if (File.Exists(logPath) && new FileInfo(logPath).Length > 1_000_000)
        {
            File.Delete(logPath);
        }
        var msg = $"[{DateTime.Now:yyyy-MM-dd HH:mm:ss}] {summary}\n{exception}\n\n";
        File.AppendAllText(logPath, msg);
    }

    protected override void OnLaunched(LaunchActivatedEventArgs args)
    {
        _window = new MainWindow();
        _window.Activate();
    }
}
