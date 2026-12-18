using SkiaSharp;
using ImageResize.Models;

namespace ImageResize.Services;

/// <summary>图片加载流程：解码 → EXIF 摆正 → 限制工作尺寸。</summary>
public static class ImageLoader
{
    /// <summary>加载工作区的最长边上限，避免超大图片占用工作内存。</summary>
    public const int MaxWorkDim = 4096;

    public static LoadedImage Load(string path, int maxDim = MaxWorkDim)
    {
        var (kind, _) = ImageFormat.Detect(path);
        var fileBytes = new FileInfo(path).Length;

        using var codec = SKCodec.Create(path) ?? throw new InvalidOperationException("无法解析图片");

        // 摆正后的原始尺寸（宽高互换对应 90°/270° 方向）
        var origin = codec.EncodedOrigin;
        bool swap = origin is SKEncodedOrigin.RightTop
            or SKEncodedOrigin.RightBottom
            or SKEncodedOrigin.LeftTop
            or SKEncodedOrigin.LeftBottom;
        var sourceWidth = swap ? codec.Info.Height : codec.Info.Width;
        var sourceHeight = swap ? codec.Info.Width : codec.Info.Height;

        // 解码期按 2 的幂降采样：支持缩放解码的 codec（如 JPEG/WebP）直接解出小图，
        // 不支持缩放的 codec（如 PNG）返回原尺寸，再由下方 DownsampleToCap 兜底
        int sample = ImageMath.InSampleSizeForCap(codec.Info.Width, codec.Info.Height, maxDim);
        var decodedSize = sample > 1
            ? codec.GetScaledDimensions(1f / sample)
            : new SKSizeI(codec.Info.Width, codec.Info.Height);
        if (decodedSize.Width <= 0 || decodedSize.Height <= 0)
        {
            decodedSize = new SKSizeI(codec.Info.Width, codec.Info.Height);
        }

        var info = new SKImageInfo(decodedSize.Width, decodedSize.Height, SKColorType.Bgra8888, SKAlphaType.Premul);
        var raw = new SKBitmap(info);
        SKBitmap oriented;
        try
        {
            var result = codec.GetPixels(info, raw.GetPixels());
            if (result != SKCodecResult.Success && result != SKCodecResult.IncompleteInput)
                throw new InvalidOperationException($"解码失败：{result}");
            oriented = ExifOrientation.Apply(raw, origin);
        }
        catch
        {
            raw.Dispose();
            throw;
        }
        if (!ReferenceEquals(oriented, raw)) raw.Dispose();

        var bitmap = oriented;
        if (Math.Max(bitmap.Width, bitmap.Height) > maxDim)
        {
            try
            {
                var down = ImageOps.DownsampleToCap(bitmap, maxDim);
                if (!ReferenceEquals(down, bitmap)) bitmap.Dispose();
                bitmap = down;
            }
            catch
            {
                bitmap.Dispose();
                throw;
            }
        }

        return new LoadedImage(
            Bitmap: bitmap,
            Format: kind,
            WebpLossless: kind == ImageFormatKind.Webp && ImageFormat.IsWebpLossless(path),
            SourceWidth: sourceWidth,
            SourceHeight: sourceHeight,
            SourceFileBytes: fileBytes);
    }
}
