using SkiaSharp;

namespace ImageResize.Services;

/// <summary>按 EXIF 方向标记摆正位图。</summary>
public static class ExifOrientation
{
    /// <summary>
    /// 把解码后的原始位图按 EXIF 方向摆正。
    /// TopLeft 直接返回 src；其余方向返回新位图，调用方负责释放 src。
    /// </summary>
    public static SKBitmap Apply(SKBitmap src, SKEncodedOrigin origin)
    {
        int w = src.Width;
        int h = src.Height;
        return origin switch
        {
            SKEncodedOrigin.TopLeft => src,
            // 水平镜像：dst(x,y)=src(W-1-x,y)
            SKEncodedOrigin.TopRight => ImageOps.ApplyMatrix(src, w, h,
                new SKMatrix { ScaleX = -1, SkewX = 0, TransX = w, SkewY = 0, ScaleY = 1, TransY = 0, Persp2 = 1 }),
            // 旋转 180°：dst(x,y)=src(W-1-x,H-1-y)
            SKEncodedOrigin.BottomRight => ImageOps.ApplyMatrix(src, w, h,
                new SKMatrix { ScaleX = -1, SkewX = 0, TransX = w, SkewY = 0, ScaleY = -1, TransY = h, Persp2 = 1 }),
            // 垂直镜像：dst(x,y)=src(x,H-1-y)
            SKEncodedOrigin.BottomLeft => ImageOps.ApplyMatrix(src, w, h,
                new SKMatrix { ScaleX = 1, SkewX = 0, TransX = 0, SkewY = 0, ScaleY = -1, TransY = h, Persp2 = 1 }),
            // 主对角线转置：dst(x,y)=src(y,x)，宽高互换
            SKEncodedOrigin.LeftTop => ImageOps.ApplyMatrix(src, h, w,
                new SKMatrix { ScaleX = 0, SkewX = 1, TransX = 0, SkewY = 1, ScaleY = 0, TransY = 0, Persp2 = 1 }),
            // 顺时针 90°：dst(x,y)=src(y,H-1-x)，宽高互换
            SKEncodedOrigin.RightTop => ImageOps.ApplyMatrix(src, h, w,
                new SKMatrix { ScaleX = 0, SkewX = -1, TransX = h, SkewY = 1, ScaleY = 0, TransY = 0, Persp2 = 1 }),
            // 副对角线转置：dst(x,y)=src(W-1-y,H-1-x)，宽高互换
            SKEncodedOrigin.RightBottom => ImageOps.ApplyMatrix(src, h, w,
                new SKMatrix { ScaleX = 0, SkewX = -1, TransX = h, SkewY = -1, ScaleY = 0, TransY = w, Persp2 = 1 }),
            // 顺时针 270°（逆时针 90°）：dst(x,y)=src(W-1-y,x)，宽高互换
            SKEncodedOrigin.LeftBottom => ImageOps.ApplyMatrix(src, h, w,
                new SKMatrix { ScaleX = 0, SkewX = 1, TransX = 0, SkewY = -1, ScaleY = 0, TransY = w, Persp2 = 1 }),
            _ => src,
        };
    }
}
