using ImageResize.Controls;
using ImageResize.Models;
using ImageResize.Services;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using SkiaSharp;
using System.Linq;
using Windows.ApplicationModel.DataTransfer;
using Windows.Foundation;
using Windows.Graphics;
using Windows.Storage.Pickers;
using Windows.UI;
using Windows.UI.ViewManagement;

namespace ImageResize;

/// <summary>界面与编辑流程编排（对应参考应用 MainActivity）。</summary>
public sealed partial class MainWindow : Window
{
    /// <summary>当前编辑中的位图（加载 → 剪裁/缩放/旋转循环替换）。</summary>
    private SkiaSharp.SKBitmap? _current;

    /// <summary>本次加载的源图片信息。</summary>
    private LoadedImage? _source;

    private string? _sourcePath;
    private bool _busy;

    /// <summary>成功小字的自动消失计时器（全局唯一：重显消息时先 Stop 再重启，避免叠加多个计时器）。</summary>
    private DispatcherQueueTimer? _toastTimer;

    /// <summary>比例锁定按钮组。</summary>
    private ToggleButton[] _ratioButtons = Array.Empty<ToggleButton>();

    /// <summary>当前比例预设：free / 1:1 / 4:3 / 3:4 / 16:9 / 9:16 / original。</summary>
    private string _ratioTag = "free";

    /// <summary>画布内缩（逻辑像素）：给剪裁框描边留白，避免贴边时溢出图片边界。</summary>
    private const double CanvasInset = 12;

    /// <summary>自定义系统背景（桌面亚克力 Thin / Mica Alt 回退）。</summary>
    private readonly FluentBackdrop _backdrop = new();
    private readonly AccessibilitySettings _accessibility = new();
    private readonly UISettings _uiSettings = new();
    private Microsoft.UI.System.ThemeSettings? _themeSettings;

    public MainWindow()
    {
        InitializeComponent();
        Title = "图片工具";

        // 高对比度 / 系统颜色在运行中变化时同步刷新（部分事件在后台线程触发，切回 UI 线程）
        try
        {
            _themeSettings = Microsoft.UI.System.ThemeSettings.CreateForWindowId(AppWindow.Id);
            _themeSettings.Changed += (_, _) => DispatcherQueue.TryEnqueue(ApplyChromeTheme);
        }
        catch
        {
            _themeSettings = null;
        }
        try
        {
            _uiSettings.ColorValuesChanged += (_, _) => DispatcherQueue.TryEnqueue(ApplyChromeTheme);
        }
        catch
        {
            // 颜色设置事件不可用时保持当前主题
        }

        // 背景材质：自定义 SystemBackdrop 优先桌面亚克力（真模糊）并带主题染色
        _backdrop.AttachStateChanged += ApplyChromeTheme;
        ApplyChromeTheme();
        SystemBackdrop = _backdrop;

        // 标题栏：内容延伸进标题栏，让背景材质覆盖到窗口顶部；拖动区只放标题，不放交互控件
        ExtendsContentIntoTitleBar = true;
        SetTitleBar(AppTitleBar);
        RootGrid.ActualThemeChanged += (_, _) =>
        {
            UpdateCaptionColors();
            ApplyChromeTheme();
        };
        UpdateCaptionColors();
        Activated += MainWindow_Activated;

        // WinUI 运行时不接受 XAML 里的 IsChecked="True"（ToggleButton.IsChecked 赋值失败），在代码中设置
        ModeCrop.IsChecked = true;
        _ratioButtons = new[] { RatioFree, Ratio11, Ratio43, Ratio34, Ratio169, Ratio916, RatioOriginal };
        RatioFree.IsChecked = true;
        CropOverlay.CropChanged += _ => UpdateInfo();

        // AppWindow 尺寸/坐标用物理像素，需按显示缩放换算；在内容加载后取实际缩放比并居中
        ((FrameworkElement)Content).Loaded += async (_, _) =>
        {
            try
            {
                double scale = ((FrameworkElement)Content).XamlRoot.RasterizationScale;
                int width = (int)(1100 * scale);
                int height = (int)(760 * scale);
                var area = Microsoft.UI.Windowing.DisplayArea.GetFromWindowId(
                    AppWindow.Id, Microsoft.UI.Windowing.DisplayAreaFallback.Nearest);
                var work = area.WorkArea;
                width = Math.Min(width, work.Width);
                height = Math.Min(height, work.Height);
                AppWindow.MoveAndResize(new RectInt32(
                    work.X + (work.Width - width) / 2,
                    work.Y + (work.Height - height) / 2,
                    width,
                    height));
                if (AppWindow.Presenter is Microsoft.UI.Windowing.OverlappedPresenter presenter)
                {
                    presenter.PreferredMinimumWidth = (int)(860 * scale);
                    presenter.PreferredMinimumHeight = (int)(620 * scale);
                }
                // 标题栏图标（单文件发布时随内容解压到 BaseDirectory）
                AppWindow.SetIcon(System.IO.Path.Combine(AppContext.BaseDirectory, "Assets", "AppIcon.ico"));
            }
            catch
            {
                // 缩放信息不可用时跳过
            }

            // 支持命令行直接打开图片（如 ImageResize.exe 图片路径），也便于自动化验证
            var argv = Environment.GetCommandLineArgs();
            if (argv.Length > 1 && File.Exists(argv[1]))
            {
                await LoadAsync(argv[1]);
            }
        };

        UpdateModeUi();
    }

    private bool IsDarkTheme()
    {
        var theme = RootGrid.ActualTheme;
        if (theme == ElementTheme.Dark) return true;
        if (theme == ElementTheme.Light) return false;
        return Application.Current.RequestedTheme == ApplicationTheme.Dark;
    }

    /// <summary>同步系统背景与标题栏的深浅色 / 高对比度状态，并在控制器不可用时提供纯色兜底。</summary>
    private void ApplyChromeTheme()
    {
        bool dark = IsDarkTheme();
        bool highContrast = false;
        Color hcColor = Color.FromArgb(255, 0, 0, 0);
        try
        {
            highContrast = _themeSettings?.HighContrast ?? _accessibility.HighContrast;
            if (highContrast) hcColor = _uiSettings.GetColorValue(UIColorType.Background);
        }
        catch
        {
            // 辅助功能/颜色设置不可用时按普通主题处理
        }

        _backdrop.SetTheme(dark, highContrast, hcColor);

        // 仅在实际挂载成功时保持透明让系统背景透出；不支持或挂载失败时提供纯色兜底
        if (_backdrop.IsAttached)
        {
            RootGrid.Background = null;
        }
        else
        {
            RootGrid.Background = new SolidColorBrush(highContrast
                ? hcColor
                : dark
                    ? Color.FromArgb(255, 0x0B, 0x0F, 0x14)
                    : Color.FromArgb(255, 0xF5, 0xF7, 0xFA));
        }
    }

    private void MainWindow_Activated(object sender, WindowActivatedEventArgs args)
    {
        bool active = args.WindowActivationState != WindowActivationState.Deactivated;
        _backdrop.SetActive(active);
    }

    /// <summary>自定义标题栏后，最小化/最大化/关闭按钮需透明底并手动跟随深浅色。</summary>
    private void UpdateCaptionColors()
    {
        try
        {
            var bar = AppWindow.TitleBar;
            bool dark = RootGrid.ActualTheme == ElementTheme.Dark;
            var transparent = Microsoft.UI.Colors.Transparent;
            var fg = dark
                ? Microsoft.UI.ColorHelper.FromArgb(255, 255, 255, 255)
                : Microsoft.UI.ColorHelper.FromArgb(255, 0, 0, 0);

            bar.ButtonBackgroundColor = transparent;
            bar.ButtonInactiveBackgroundColor = transparent;
            bar.ButtonForegroundColor = fg;
            bar.ButtonInactiveForegroundColor = dark
                ? Microsoft.UI.ColorHelper.FromArgb(255, 0x8A, 0x8A, 0x8A)
                : Microsoft.UI.ColorHelper.FromArgb(255, 0x5D, 0x5D, 0x5D);
            bar.ButtonHoverForegroundColor = fg;
            bar.ButtonHoverBackgroundColor = dark
                ? Microsoft.UI.ColorHelper.FromArgb(0x24, 255, 255, 255)
                : Microsoft.UI.ColorHelper.FromArgb(0x14, 0, 0, 0);
            bar.ButtonPressedForegroundColor = fg;
            bar.ButtonPressedBackgroundColor = dark
                ? Microsoft.UI.ColorHelper.FromArgb(0x14, 255, 255, 255)
                : Microsoft.UI.ColorHelper.FromArgb(0x0A, 0, 0, 0);
        }
        catch
        {
            // 少数系统版本不支持标题栏配色定制，保持系统默认即可
        }
    }

    // ---------------------------------------------------------------- 加载

    private async void BtnPick_Click(object sender, RoutedEventArgs e)
    {
        var picker = new FileOpenPicker();
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
        picker.SuggestedStartLocation = PickerLocationId.PicturesLibrary;
        foreach (var ext in new[]
                 { ".jpg", ".jpeg", ".png", ".webp", ".bmp", ".gif", ".heic", ".heif", ".tif", ".tiff" })
        {
            picker.FileTypeFilter.Add(ext);
        }
        var file = await picker.PickSingleFileAsync();
        if (file != null) await LoadAsync(file.Path);
    }

    private async Task LoadAsync(string path)
    {
        if (_busy) return;
        SetBusy(true);
        HideFeedback();
        InfoText.Text = "加载中…";
        try
        {
            var img = await Task.Run(() => ImageLoader.Load(path));
            try
            {
                await ReplaceCurrentAsync(img.Bitmap);
            }
            catch
            {
                if (!ReferenceEquals(img.Bitmap, _current)) img.Bitmap.Dispose();
                throw;
            }
            _source = img;
            _sourcePath = path;
            // 与 Android/macOS 对齐：加载新图后比例恢复为“自由”
            SelectRatioTag("free");
            CropOverlay.SetAspectRatio(null);
            ResetCropForCurrentImage();
        }
        catch (Exception ex)
        {
            ShowFeedback($"加载失败：{ex.Message}", InfoBarSeverity.Error);
            UpdateInfo();
        }
        finally
        {
            SetBusy(false);
        }
    }

    // ---------------------------------------------------------------- 剪裁 / 缩放 / 旋转

    private void BtnApplyCrop_Click(object sender, RoutedEventArgs e)
    {
        if (_current == null) return;
        Rect norm = CropOverlay.CropRectNorm;
        var bmp = _current;
        var normRect = new SKRect((float)norm.Left, (float)norm.Top, (float)norm.Right, (float)norm.Bottom);
        var selection = CropMath.PixelSelection(normRect, bmp.Width, bmp.Height);
        var fitted = CropMath.ConstrainedRect(_ratioTag, bmp.Width, bmp.Height, selection);
        if (fitted.Left == 0 && fitted.Top == 0 && fitted.Width == bmp.Width && fitted.Height == bmp.Height)
        {
            ShowFeedback("选框已覆盖全图，无需剪裁", InfoBarSeverity.Informational);
            return;
        }
        RunImageOp("剪裁", b => ImageOps.Crop(b, fitted));
    }

    private void BtnApplyResize_Click(object sender, RoutedEventArgs e)
    {
        if (_current == null) return;
        int percent = (int)PercentSlider.Value;
        if (percent >= 100)
        {
            ShowFeedback("比例已是 100%，无需缩放", InfoBarSeverity.Informational);
            return;
        }
        RunImageOp("缩放", bmp => ImageOps.ScaleByPercent(bmp, percent));
    }

    private void BtnRotateLeft_Click(object sender, RoutedEventArgs e) => Rotate(clockwise: false);

    private void BtnRotateRight_Click(object sender, RoutedEventArgs e) => Rotate(clockwise: true);

    private void Rotate(bool clockwise)
    {
        if (_current == null) return;
        RunImageOp(clockwise ? "顺时针旋转" : "逆时针旋转",
            bmp => ImageOps.Rotate(bmp, clockwise));
    }

    private async void RunImageOp(string name, Func<SkiaSharp.SKBitmap, SkiaSharp.SKBitmap> op)
    {
        var bmp = _current;
        if (bmp == null || _busy) return;
        SetBusy(true);
        try
        {
            var next = await Task.Run(() => op(bmp));
            if (ReferenceEquals(next, bmp))
            {
                // 无操作（目标尺寸/选区与当前一致）时操作直接返回源位图，不能释放或替换它
                ShowFeedback($"{name}完成：尺寸未变化（{next.Width}×{next.Height}）", InfoBarSeverity.Informational);
                return;
            }
            try
            {
                await ReplaceCurrentAsync(next);
            }
            catch
            {
                if (!ReferenceEquals(next, bmp) && !ReferenceEquals(next, _current)) next.Dispose();
                throw;
            }
            ResetCropForCurrentImage();
            ShowFeedback($"{name}完成：{next.Width}×{next.Height}", InfoBarSeverity.Success);
        }
        catch (Exception ex)
        {
            ShowFeedback($"{name}失败：{ex.Message}", InfoBarSeverity.Error);
        }
        finally
        {
            SetBusy(false);
        }
    }

    // ---------------------------------------------------------------- 保存

    private async void BtnSave_Click(object sender, RoutedEventArgs e)
    {
        var bmp = _current;
        var img = _source;
        if (bmp == null || img == null || _busy) return;

        // 保存保持原格式：HEIF 源无法编码，回退 JPEG（与参考实现一致）
        var (choiceLabel, ext) = img.Format switch
        {
            ImageFormatKind.Png => ("PNG 图片", ".png"),
            ImageFormatKind.Webp => ("WebP 图片", ".webp"),
            _ => ("JPEG 图片", ".jpg"),
        };

        var picker = new FileSavePicker();
        WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
        picker.SuggestedStartLocation = PickerLocationId.PicturesLibrary;
        var stem = _sourcePath is null ? "image" : System.IO.Path.GetFileNameWithoutExtension(_sourcePath);
        picker.SuggestedFileName = $"{stem}-edit";
        picker.FileTypeChoices.Add(choiceLabel, new List<string> { ext });

        var file = await picker.PickSaveFileAsync();
        if (file == null) return;

        SetBusy(true);
        try
        {
            // 恒定压缩率编码：与源图保持相同的每像素字节
            var encoded = await Task.Run(() => ImageEncoder.Encode(
                bmp, img.Format, img.SourceFileBytes,
                (long)img.SourceWidth * img.SourceHeight, img.WebpLossless));
            await File.WriteAllBytesAsync(file.Path, encoded.Bytes);
            long kb = (encoded.Bytes.Length + 1023) / 1024;
            ShowFeedback($"已保存：{file.Path}（{kb} KB）", InfoBarSeverity.Success);
        }
        catch (Exception ex)
        {
            ShowFeedback($"保存失败：{ex.Message}", InfoBarSeverity.Error);
        }
        finally
        {
            SetBusy(false);
        }
    }

    // ---------------------------------------------------------------- 拖放

    private void CanvasHost_DragOver(object sender, DragEventArgs e)
    {
        e.AcceptedOperation = DataPackageOperation.Copy;
        e.Handled = true;
    }

    private async void CanvasHost_Drop(object sender, DragEventArgs e)
    {
        try
        {
            var items = await e.DataView.GetStorageItemsAsync();
            var file = items.OfType<Windows.Storage.StorageFile>().FirstOrDefault();
            if (file != null) await LoadAsync(file.Path);
            e.Handled = true;
        }
        catch
        {
            // 非文件拖放，忽略
        }
    }

    // ---------------------------------------------------------------- UI 状态

    private SoftwareBitmapSource? _imageSource;

    /// <summary>
    /// 先把新位图转成 UI 图像源，成功后再原子替换当前位图/源并释放旧资源；
    /// 转换失败时保留旧状态，由调用方释放新位图。
    /// </summary>
    private async Task ReplaceCurrentAsync(SKBitmap next)
    {
        var source = await SkiaImageSource.ToImageSourceAsync(next);
        var oldBitmap = _current;
        var oldSource = _imageSource;
        _current = next;
        _imageSource = source;
        ImageCtrl.Source = source;
        SyncImageRect();
        oldSource?.Dispose();
        if (!ReferenceEquals(oldBitmap, next)) oldBitmap?.Dispose();
    }

    /// <summary>计算位图在画布中的实际显示区域（fitCenter），同步给剪裁覆盖层。</summary>
    private void SyncImageRect()
    {
        var bmp = _current;
        double dw = CanvasHost.ActualWidth;
        double dh = CanvasHost.ActualHeight;
        if (bmp == null || dw <= 0 || dh <= 0)
        {
            CropOverlay.SetImageRect(null);
            return;
        }
        // 留出 CanvasInset 内缩，给剪裁框白线 + 深色描边留白，避免满图剪裁时溢出图片边界
        double availW = Math.Max(1, dw - 2 * CanvasInset);
        double availH = Math.Max(1, dh - 2 * CanvasInset);
        double scale = Math.Min(availW / bmp.Width, availH / bmp.Height);
        double w = bmp.Width * scale;
        double h = bmp.Height * scale;
        double left = (dw - w) / 2;
        double top = (dh - h) / 2;
        CropOverlay.SetImageRect(new Rect(left, top, w, h));
    }

    private void CanvasHost_SizeChanged(object sender, SizeChangedEventArgs e) => SyncImageRect();

    private void BtnFull_Click(object sender, RoutedEventArgs e)
    {
        // 与 Android/macOS 对齐：全选同时把比例恢复为“自由”
        SelectRatioTag("free");
        CropOverlay.SetAspectRatio(null);
        ResetCropSelection();
    }

    /// <summary>比例预设单选：再次点击已选按钮时保持选中，并重置为居中最大选区。</summary>
    private void Ratio_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not ToggleButton button) return;
        SelectRatioTag(button.Tag?.ToString() ?? "free");
        CropOverlay.SetAspectRatio(RatioValue(_ratioTag));
        ResetCropSelection();
    }

    private void SelectRatioTag(string tag)
    {
        _ratioTag = tag;
        foreach (var button in _ratioButtons)
        {
            button.IsChecked = string.Equals(button.Tag?.ToString(), tag, StringComparison.Ordinal);
        }
    }

    /// <summary>比例预设对应的像素宽高比（宽/高）；null 表示自由。</summary>
    private double? RatioValue(string tag) => tag switch
    {
        "1:1" => 1.0,
        "4:3" => 4.0 / 3.0,
        "3:4" => 3.0 / 4.0,
        "16:9" => 16.0 / 9.0,
        "9:16" => 9.0 / 16.0,
        // 原图：与 Android/macOS 一致，按当前工作图（已应用裁剪/缩放/旋转后的位图）尺寸
        "original" => _current is { Height: > 0 } b ? (double)b.Width / b.Height : null,
        _ => null,
    };

    /// <summary>换图/编辑后重置选区：原图比例需按新工作图重算，其余预设比例不变。</summary>
    private void ResetCropForCurrentImage()
    {
        if (_ratioTag == "original")
        {
            CropOverlay.SetAspectRatio(RatioValue(_ratioTag));
        }
        ResetCropSelection();
    }

    /// <summary>
    /// 按当前比例预设计算居中的最大整数像素选区，并把同一归一化矩形交给覆盖层，
    /// 保证画布选框、信息栏尺寸与实际剪裁输出完全一致。
    /// </summary>
    private void ResetCropSelection()
    {
        var bmp = _current;
        if (bmp == null)
        {
            CropOverlay.SetCropRect(new Rect(0, 0, 1, 1));
            return;
        }
        var full = new PixelRect(0, 0, bmp.Width, bmp.Height);
        var fitted = CropMath.ConstrainedRect(_ratioTag, bmp.Width, bmp.Height, full);
        CropOverlay.SetCropRect(new Rect(
            (double)fitted.Left / bmp.Width,
            (double)fitted.Top / bmp.Height,
            (double)fitted.Width / bmp.Width,
            (double)fitted.Height / bmp.Height));
    }

    private void BtnQuick_Click(object sender, RoutedEventArgs e)
    {
        if (sender is Button b && int.TryParse(b.Tag?.ToString(), out var percent))
        {
            PercentSlider.Value = percent;
            PercentText.Text = $"{percent}%";
            UpdateInfo();
        }
    }

    private void PercentSlider_ValueChanged(object sender, RangeBaseValueChangedEventArgs e)
    {
        if (PercentText == null) return;
        PercentText.Text = $"{(int)PercentSlider.Value}%";
        UpdateInfo();
    }

    private void Mode_Checked(object sender, RoutedEventArgs e) => UpdateModeUi();

    private void SetBusy(bool busy)
    {
        _busy = busy;
        BusyRing.IsActive = busy;
        BusyRing.Visibility = busy ? Visibility.Visible : Visibility.Collapsed;
        BtnPick.IsEnabled = !busy;
        UpdateModeUi();
    }

    private void UpdateModeUi()
    {
        bool has = _current != null;
        bool cropMode = ModeCrop.IsChecked == true;
        bool resizeMode = ModeResize.IsChecked == true;
        bool rotateMode = ModeRotate.IsChecked == true;
        bool enabled = has && !_busy;

        EmptyHint.Visibility = has ? Visibility.Collapsed : Visibility.Visible;
        CropOverlay.Visibility = has && cropMode ? Visibility.Visible : Visibility.Collapsed;
        CropControls.Visibility = has && cropMode ? Visibility.Visible : Visibility.Collapsed;
        ResizeControls.Visibility = has && resizeMode ? Visibility.Visible : Visibility.Collapsed;
        RotateControls.Visibility = has && rotateMode ? Visibility.Visible : Visibility.Collapsed;

        CropOverlay.IsHitTestVisible = has && cropMode && !_busy;
        BtnSave.IsEnabled = enabled;
        BtnFull.IsEnabled = enabled;
        BtnApplyCrop.IsEnabled = enabled;
        BtnApplyResize.IsEnabled = enabled;
        BtnRotateLeft.IsEnabled = enabled;
        BtnRotateRight.IsEnabled = enabled;
        Btn25.IsEnabled = enabled;
        Btn50.IsEnabled = enabled;
        Btn75.IsEnabled = enabled;
        PercentSlider.IsEnabled = enabled;
        foreach (var button in _ratioButtons) button.IsEnabled = enabled;
        ModeCrop.IsEnabled = !_busy;
        ModeResize.IsEnabled = !_busy;
        ModeRotate.IsEnabled = !_busy;
        UpdateInfo();
    }

    private void UpdateInfo()
    {
        var bmp = _current;
        var img = _source;
        if (bmp == null || img == null)
        {
            InfoText.Text = "请选择一张图片开始";
            return;
        }
        string label = FormatLabel(img);
        if (ModeCrop.IsChecked == true)
        {
            Rect n = CropOverlay.CropRectNorm;
            var normRect = new SKRect((float)n.Left, (float)n.Top, (float)n.Right, (float)n.Bottom);
            var selection = CropMath.PixelSelection(normRect, bmp.Width, bmp.Height);
            var fitted = CropMath.ConstrainedRect(_ratioTag, bmp.Width, bmp.Height, selection);
            InfoText.Text = $"{bmp.Width}×{bmp.Height} · 选区 {fitted.Width}×{fitted.Height}" +
                            $" · 原图 {img.SourceWidth}×{img.SourceHeight} {label}";
        }
        else if (ModeRotate.IsChecked == true)
        {
            InfoText.Text = $"旋转模式 · 当前 {bmp.Width}×{bmp.Height}" +
                            $" · 原图 {img.SourceWidth}×{img.SourceHeight} {label}";
        }
        else
        {
            int p = (int)PercentSlider.Value;
            int tw = ImageMath.TargetSize(bmp.Width, p);
            int th = ImageMath.TargetSize(bmp.Height, p);
            InfoText.Text = $"{p}%：{bmp.Width}×{bmp.Height} → {tw}×{th}" +
                            $" · 原图 {img.SourceWidth}×{img.SourceHeight} {label}";
        }
    }

    private static string FormatLabel(LoadedImage img) => img.Format switch
    {
        ImageFormatKind.Jpeg => "JPEG",
        ImageFormatKind.Png => "PNG",
        ImageFormatKind.Webp => img.WebpLossless ? "WebP(无损)" : "WebP",
        ImageFormatKind.Heif => "HEIF→JPEG",
        _ => "JPEG",
    };

    /// <summary>
    /// 显示反馈。错误沿用底部 InfoBar（红色、可换行、不自动关闭，直到下次加载/隐藏）；
    /// 其余（成功/提示）用画布底部一行小字覆盖层呈现，约 2 秒后自动消失，不参与布局。
    /// </summary>
    private void ShowFeedback(string message, InfoBarSeverity severity)
    {
        if (severity == InfoBarSeverity.Error)
        {
            HideToast();
            Feedback.Severity = severity;
            Feedback.Message = message;
            Feedback.IsOpen = true;
            return;
        }

        // 成功/提示：一行小字覆盖在画布底部，新消息替换旧消息并重置计时
        Feedback.IsOpen = false;
        ToastText.Text = message;
        SuccessToast.Visibility = Visibility.Visible;
        if (_toastTimer == null)
        {
            _toastTimer = DispatcherQueue.CreateTimer();
            _toastTimer.IsRepeating = false;
            _toastTimer.Tick += (_, _) => SuccessToast.Visibility = Visibility.Collapsed;
        }
        _toastTimer.Stop();
        _toastTimer.Interval = TimeSpan.FromSeconds(2);
        _toastTimer.Start();
    }

    private void HideToast()
    {
        _toastTimer?.Stop();
        SuccessToast.Visibility = Visibility.Collapsed;
    }

    private void HideFeedback()
    {
        HideToast();
        Feedback.IsOpen = false;
    }
}
