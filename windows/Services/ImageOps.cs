using SkiaSharp;

namespace ImageResize.Services;

/// <summary>缩放、裁剪与旋转操作。</summary>
public static class ImageOps
{
    private static readonly SKSamplingOptions LinearSampling =
        new(SKFilterMode.Linear, SKMipmapMode.None);

    /// <summary>
    /// 按百分比缩小图片。为避免一次缩小带来的锯齿，先按 1/2 逐级下采样；
    /// 目标尺寸到达后，再做一次线性插值缩放到精确目标尺寸。
    /// 缩放不变形，只改变边长尺寸。
    /// 返回的位图可能是 <paramref name="src"/> 本身（目标尺寸等于源尺寸时）；
    /// 否则调用方拥有返回位图，且中间产物已在链内释放。
    /// </summary>
    public static SKBitmap ScaleByPercent(SKBitmap src, int percent)
    {
        if (percent is < 1 or > 100) throw new ArgumentOutOfRangeException(nameof(percent), "百分比须在 1~100 之间");
        var targetW = ImageMath.TargetSize(src.Width, percent);
        var targetH = ImageMath.TargetSize(src.Height, percent);
        if (targetW == src.Width && targetH == src.Height) return src;

        var cur = src;
        try
        {
            while (cur.Width / 2 >= targetW && cur.Height / 2 >= targetH)
            {
                var next = Scale(cur, cur.Width / 2, cur.Height / 2);
                if (!ReferenceEquals(cur, src)) cur.Dispose();
                cur = next;
            }
            if (cur.Width != targetW || cur.Height != targetH)
            {
                var next = Scale(cur, targetW, targetH);
                if (!ReferenceEquals(cur, src)) cur.Dispose();
                cur = next;
            }
            return cur;
        }
        catch
        {
            if (!ReferenceEquals(cur, src)) cur.Dispose();
            throw;
        }
    }

    /// <summary>裁剪指定整数像素矩形。若覆盖全图则原样返回。</summary>
    public static SKBitmap Crop(SKBitmap src, PixelRect rect)
    {
        if (rect.Left < 0 || rect.Top < 0 || rect.Right > src.Width || rect.Bottom > src.Height ||
            rect.Width <= 0 || rect.Height <= 0)
        {
            throw new ArgumentOutOfRangeException(nameof(rect), "裁剪区域超出图片范围");
        }
        if (rect.Left == 0 && rect.Top == 0 && rect.Width == src.Width && rect.Height == src.Height) return src;

        var sub = new SKBitmap();
        try
        {
            if (!src.ExtractSubset(sub, new SKRectI(rect.Left, rect.Top, rect.Right, rect.Bottom)))
                throw new InvalidOperationException("裁剪失败");
            var copy = sub.Copy();
            if (copy == null) throw new InvalidOperationException("裁剪失败");
            return copy;
        }
        finally
        {
            sub.Dispose();
        }
    }

    /// <summary>
    /// 顺时针或逆时针旋转 90°。只做像素重排，不插值、不改变像素内容；
    /// 结果宽高互换。
    /// </summary>
    public static SKBitmap Rotate(SKBitmap src, bool clockwise)
    {
        int dstW = src.Height;
        int dstH = src.Width;
        // 像素中心连续坐标映射：顺时针 (x,y)→(H-y,x)，逆时针 (x,y)→(y,W-x)
        var matrix = clockwise
            ? new SKMatrix { ScaleX = 0, SkewX = -1, TransX = dstW, SkewY = 1, ScaleY = 0, TransY = 0, Persp2 = 1 }
            : new SKMatrix { ScaleX = 0, SkewX = 1, TransX = 0, SkewY = -1, ScaleY = 0, TransY = dstH, Persp2 = 1 };
        return ApplyMatrix(src, dstW, dstH, matrix);
    }

    /// <summary>把位图按给定矩阵绘制到新位图（仅用于无缩放的精确像素变换）。</summary>
    internal static SKBitmap ApplyMatrix(SKBitmap src, int width, int height, SKMatrix matrix)
    {
        var dst = new SKBitmap(new SKImageInfo(width, height, src.ColorType, src.AlphaType));
        try
        {
            using var canvas = new SKCanvas(dst);
            canvas.Clear(SKColors.Transparent);
            canvas.SetMatrix(matrix);
            // 整数像素对齐的纯旋转/翻转用最近邻采样，保证像素原样搬运
            canvas.DrawBitmap(src, 0, 0,
                new SKSamplingOptions(SKFilterMode.Nearest, SKMipmapMode.None), null);
            return dst;
        }
        catch
        {
            dst.Dispose();
            throw;
        }
    }

    /// <summary>
    /// 逐级 1/2 下采样，直到最长边不超过 <paramref name="maxDim"/>；
    /// 最后一级若只需小幅缩小，则直接按比例缩到上限，避免临界尺寸被多降一级。
    /// </summary>
    public static SKBitmap DownsampleToCap(SKBitmap src, int maxDim)
    {
        if (maxDim <= 0) throw new ArgumentOutOfRangeException(nameof(maxDim), "上限必须为正数");
        var cur = src;
        try
        {
            while (Math.Max(cur.Width, cur.Height) > maxDim)
            {
                int longest = Math.Max(cur.Width, cur.Height);
                int w, h;
                if (longest / 2 >= maxDim)
                {
                    w = Math.Max(1, cur.Width / 2);
                    h = Math.Max(1, cur.Height / 2);
                }
                else
                {
                    double scale = (double)maxDim / longest;
                    w = Math.Max(1, (int)Math.Round(cur.Width * scale));
                    h = Math.Max(1, (int)Math.Round(cur.Height * scale));
                }
                if (w == cur.Width && h == cur.Height) break;
                var next = Scale(cur, w, h);
                if (!ReferenceEquals(cur, src)) cur.Dispose();
                cur = next;
            }
            return cur;
        }
        catch
        {
            if (!ReferenceEquals(cur, src)) cur.Dispose();
            throw;
        }
    }

    private static SKBitmap Scale(SKBitmap src, int width, int height)
    {
        var dst = new SKBitmap(new SKImageInfo(width, height, SKColorType.Bgra8888, SKAlphaType.Premul));
        try
        {
            using var srcPixmap = src.PeekPixels();
            using var dstPixmap = dst.PeekPixels();
            if (srcPixmap == null || dstPixmap == null || !srcPixmap.ScalePixels(dstPixmap, LinearSampling))
            {
                throw new InvalidOperationException("缩放失败");
            }
            return dst;
        }
        catch
        {
            dst.Dispose();
            throw;
        }
    }
}
