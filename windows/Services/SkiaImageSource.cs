using System.Runtime.InteropServices;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using SkiaSharp;
using Windows.Graphics.Imaging;
using Windows.Storage.Streams;

namespace ImageResize.Services;

/// <summary>SKBitmap → WinUI 位图桥接。</summary>
public static class SkiaImageSource
{
    /// <summary>
    /// 把 Bgra8888/Premul 位图转换为可在 UI 线程使用的 SoftwareBitmapSource。
    /// 像素拷贝与 SoftwareBitmap 构造放到后台线程，避免 4096² 级大图阻塞 UI；
    /// WinRT 对象若因线程封送失败则回退到 UI 线程执行。须在 UI 线程调用。
    /// </summary>
    public static async Task<SoftwareBitmapSource> ToImageSourceAsync(SKBitmap bitmap)
    {
        int width = bitmap.Width;
        int height = bitmap.Height;

        SoftwareBitmap software;
        try
        {
            software = await Task.Run(() => CreateSoftwareBitmap(bitmap, width, height));
        }
        catch (COMException)
        {
            // 后台线程无法封送 WinRT 对象时回退到 UI 线程
            software = CreateSoftwareBitmap(bitmap, width, height);
        }

        SoftwareBitmapSource? source = null;
        try
        {
            source = new SoftwareBitmapSource();
            await source.SetBitmapAsync(software);
            return source;
        }
        catch
        {
            source?.Dispose();
            throw;
        }
        finally
        {
            software.Dispose();
        }
    }

    private static SoftwareBitmap CreateSoftwareBitmap(SKBitmap bitmap, int width, int height)
    {
        byte[] pixels = CopyPixels(bitmap, width, height);

        // IBuffer 在 CsWinRT 下没有 AsStream 扩展，用 DataWriter 装载像素
        using var writer = new DataWriter();
        writer.WriteBytes(pixels);
        var buffer = writer.DetachBuffer();

        return SoftwareBitmap.CreateCopyFromBuffer(
            buffer, BitmapPixelFormat.Bgra8, width, height,
            BitmapAlphaMode.Premultiplied);
    }

    /// <summary>直接按紧凑行距拷出像素，避免 RowBytes 不一致时的双份缓冲。</summary>
    private static byte[] CopyPixels(SKBitmap bitmap, int width, int height)
    {
        int srcStride = bitmap.RowBytes;
        int dstStride = width * 4;
        var bytes = new byte[height * dstStride];
        IntPtr src = bitmap.GetPixels();
        if (srcStride == dstStride)
        {
            Marshal.Copy(src, bytes, 0, bytes.Length);
        }
        else
        {
            for (int y = 0; y < height; y++)
            {
                Marshal.Copy(IntPtr.Add(src, y * srcStride), bytes, y * dstStride, dstStride);
            }
        }
        return bytes;
    }
}
