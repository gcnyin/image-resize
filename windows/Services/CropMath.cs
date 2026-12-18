using SkiaSharp;

namespace ImageResize.Services;

/// <summary>整数像素选区，右 / 下边界为开边界。</summary>
public readonly record struct PixelRect(int Left, int Top, int Right, int Bottom)
{
    public int Width => Right - Left;
    public int Height => Bottom - Top;
}

/// <summary>
/// 纯数学剪裁逻辑，不依赖 WinUI，便于单元测试。
/// 与 Android CropMath / macOS CropMath 保持一致的取整与比例吸附规则。
/// </summary>
public static class CropMath
{
    /// <summary>把归一化选区转换为整数像素选区（沿用旧版取整规则）。</summary>
    public static PixelRect PixelSelection(SKRect norm, int imageWidth, int imageHeight)
    {
        if (imageWidth <= 0 || imageHeight <= 0) throw new ArgumentOutOfRangeException(nameof(imageWidth), "宽高必须为正数");

        var left = Math.Clamp(RoundHalfUp(norm.Left * imageWidth), 0, imageWidth - 1);
        var top = Math.Clamp(RoundHalfUp(norm.Top * imageHeight), 0, imageHeight - 1);
        var width = Math.Clamp(RoundHalfUp(norm.Width * imageWidth), 1, imageWidth - left);
        var height = Math.Clamp(RoundHalfUp(norm.Height * imageHeight), 1, imageHeight - top);
        return new PixelRect(left, top, left + width, top + height);
    }

    /// <summary>与 Android roundToInt / macOS rounded 一致的四舍五入（半值向上）。</summary>
    private static int RoundHalfUp(float value) => (int)MathF.Floor(value + 0.5f);

    /// <summary>
    /// 在整数像素选区内吸附出居中的最大精确比例矩形。
    /// 先约分为最简单位，再令 scale=min(reqW/unitW, reqH/unitH)，向下取整后
    /// 同时乘以宽高单位，避免分别四舍五入造成 16:9 等比例漂移。
    /// 比例矩形小于一个单位时无法表示，回退到原选区。
    /// "original" 按当前工作图尺寸约分，"free" 或未知标签保持原选区。
    /// </summary>
    public static PixelRect ConstrainedRect(string ratioTag, int imageWidth, int imageHeight, PixelRect selection)
    {
        if (imageWidth <= 0 || imageHeight <= 0) throw new ArgumentOutOfRangeException(nameof(imageWidth), "宽高必须为正数");
        if (selection.Width <= 0 || selection.Height <= 0) throw new ArgumentOutOfRangeException(nameof(selection), "选区尺寸必须为正数");

        var units = RatioUnits(ratioTag, imageWidth, imageHeight);
        if (units is null) return selection;
        var (unitWidth, unitHeight) = units.Value;

        var scale = Math.Min(
            (double)selection.Width / unitWidth,
            (double)selection.Height / unitHeight);
        if (scale < 1.0) return selection;

        var wholeUnits = (int)Math.Floor(scale);
        var width = wholeUnits * unitWidth;
        var height = wholeUnits * unitHeight;
        var left = selection.Left + (selection.Width - width) / 2;
        var top = selection.Top + (selection.Height - height) / 2;
        return new PixelRect(left, top, left + width, top + height);
    }

    /// <summary>用 gcd 约分宽高比，例如 1920×1080 → 16:9。</summary>
    public static (int Width, int Height) SimplifyRatio(int width, int height)
    {
        if (width <= 0 || height <= 0) throw new ArgumentOutOfRangeException(nameof(width), "宽高必须为正数");
        var divisor = Gcd(width, height);
        return (width / divisor, height / divisor);
    }

    private static (int Width, int Height)? RatioUnits(string ratioTag, int imageWidth, int imageHeight) => ratioTag switch
    {
        "1:1" => (1, 1),
        "4:3" => (4, 3),
        "3:4" => (3, 4),
        "16:9" => (16, 9),
        "9:16" => (9, 16),
        // 原图：按当前工作图（已应用裁剪/缩放/旋转后的位图）尺寸约分
        "original" => SimplifyRatio(imageWidth, imageHeight),
        _ => null,
    };

    private static int Gcd(int a, int b)
    {
        var x = Math.Abs(a);
        var y = Math.Abs(b);
        while (y != 0)
        {
            var remainder = x % y;
            x = y;
            y = remainder;
        }
        return Math.Max(x, 1);
    }
}
