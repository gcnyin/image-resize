using System.Text.Json;

namespace ImageResize.Services;

/// <summary>窗口位置和大小（物理像素），用于下次启动恢复。</summary>
internal sealed record WindowPlacement(int X, int Y, int Width, int Height, bool Maximized);

internal static class WindowPlacementStore
{
    private static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "ImageResize", "window.json");

    public static WindowPlacement? Load()
    {
        try
        {
            if (!File.Exists(FilePath)) return null;
            return JsonSerializer.Deserialize<WindowPlacement>(File.ReadAllText(FilePath));
        }
        catch
        {
            return null;
        }
    }

    public static void Save(WindowPlacement placement)
    {
        try
        {
            var path = FilePath;
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllText(path, JsonSerializer.Serialize(placement));
        }
        catch
        {
            // 持久化失败不影响应用使用
        }
    }
}
