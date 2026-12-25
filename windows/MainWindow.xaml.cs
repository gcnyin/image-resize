using ImageResize.Controls;
using ImageResize.Models;
using ImageResize.Services;
using Microsoft.UI.Dispatching;
using Microsoft.UI.Input;
using Microsoft.UI.Windowing;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Controls.Primitives;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Media.Imaging;
using SkiaSharp;
using System.Diagnostics;
using System.Linq;
using System.Runtime.InteropServices;
using Windows.ApplicationModel.DataTransfer;
using Windows.Foundation;
using Windows.Graphics;
using Windows.Storage.Pickers;

namespace ImageResize;

/// <summary>界面与编辑流程编排（WinUI 3 / Fluent Design）。</summary>
public sealed partial class MainWindow : Window
{
    private SkiaSharp.SKBitmap? _current;
    private LoadedImage? _source;
    private string? _sourcePath;
    private bool _busy;

    /// <summary>反馈条自动消失计时器（全局唯一：重显消息时先 Stop 再重启）。</summary>
    private DispatcherQueueTimer? _feedbackTimer;

    /// <summary>当前比例预设：free / original / 1:1 / 4:3 / 3:4 / 16:9 / 9:16。</summary>
    private string _ratioTag = "free";

    /// <summary>当前模式：crop / resize / rotate。</summary>
    private string _modeTag = "crop";

    /// <summary>画布内缩（逻辑像素）：给裁剪框描边留白，避免贴边时溢出图片边界。</summary>
    private const double CanvasInset = 12;

    /// <summary>底部面板宽度上限：内容 720 + 两侧内边距 32。</summary>
    private const double PanelMaxWidth = 752;

    /// <summary>无图时底部面板宽度上限（紧凑空态面板，需容纳状态槽中的 InfoBar）。</summary>
    private const double PanelEmptyMaxWidth = 520;

    /// <summary>窗口 desised 最小尺寸（epx）；实际物理像素会按 DPI 换算并钳制到工作区。</summary>
    private const double MinWidthEpx = 720;
    private const double MinHeightEpx = 520;

    /// <summary>历史最多保留的状态数（含初始图片）：9 个状态 = 8 步撤销。</summary>
    private const int MaxHistory = 9;

    private readonly List<SKBitmap> _history = new();
    private readonly List<string> _historyLabels = new();
    private int _historyIndex = -1;
    private int _savedIndex = -1;

    private double _lastScale = 1.0;
    private bool _disposed;
    private bool _forceClose;
    private bool _pendingClose;
    private bool _dialogOpen;
    private bool _pickerOpen;
    private bool _saveInProgress;
    private bool _resizePending;
    private bool _preferCropFocus;
    private object? _focusBeforeBusy;
    private WindowPlacement? _lastRestoredPlacement;

    public MainWindow()
    {
        InitializeComponent();
        Title = "图片工具";

        // 标题栏：内容延伸进标题栏，让 Mica 背景覆盖到窗口顶部；按钮颜色使用系统默认（自动适配深浅色/高对比度）
        ExtendsContentIntoTitleBar = true;
        SetTitleBar(AppTitleBar);
        Activated += MainWindow_Activated;
        AppWindow.Closing += AppWindow_Closing;
        AppWindow.Changed += AppWindow_Changed;
        Closed += (_, _) =>
        {
            if (!_disposed)
            {
                SaveWindowPlacementOnClose();
                DisposeAll();
            }
        };
        RootGrid.SizeChanged += (_, _) => UpdateTitleBarChrome();

        _modeTag = "crop";
        _ratioTag = "free";
        ModeSelector.SelectedItem = ModeCrop;
        RatioSelector.SelectedItem = RatioFree;
        CropOverlay.CropChanged += _ => UpdateInfo();
        FeedbackBar.RegisterPropertyChangedCallback(InfoBar.IsOpenProperty, (_, _) =>
        {
            InfoText.Visibility = FeedbackBar.IsOpen ? Visibility.Collapsed : Visibility.Visible;
        });

        // AppWindow 尺寸/坐标用物理像素，需按显示缩放换算；在内容加载后取实际缩放比并居中
        ((FrameworkElement)Content).Loaded += async (_, _) =>
        {
            await LoadTitleBarIconAsync();
            try
            {
                var root = (FrameworkElement)Content;
                double scale = root.XamlRoot.RasterizationScale;
                var area = Microsoft.UI.Windowing.DisplayArea.GetFromWindowId(
                    AppWindow.Id, Microsoft.UI.Windowing.DisplayAreaFallback.Nearest);
                var work = area.WorkArea;
                var presenter = AppWindow.Presenter as OverlappedPresenter;

                bool restored = RestoreWindowPlacement(scale, work, presenter);
                if (!restored)
                {
                    int width = Math.Min((int)(1100 * scale), work.Width);
                    int height = Math.Min((int)(760 * scale), work.Height);
                    AppWindow.MoveAndResize(new RectInt32(
                        work.X + (work.Width - width) / 2,
                        work.Y + (work.Height - height) / 2,
                        width,
                        height));
                }
                ApplyMinSize(scale, work, presenter);
                _lastScale = scale;
                root.XamlRoot.Changed += XamlRoot_Changed;
            }
            catch
            {
                // 缩放信息不可用时跳过
            }
            UpdateTitleBarChrome();
            DispatcherQueue.TryEnqueue(EnsureWindowAtLeastMin);

            // 支持命令行直接打开图片（如 ImageResize.exe 图片路径），也便于自动化验证
            var argv = Environment.GetCommandLineArgs();
            if (argv.Length > 1 && File.Exists(argv[1]))
            {
                await LoadAsync(argv[1], confirmDiscard: false);
            }
            else
            {
                BtnPick.Focus(FocusState.Programmatic);
            }
        };

        UpdateTitle();
        UpdateModeUi();
        UpdateTitleBarChrome();
    }

    // ---------------------------------------------------------------- 标题栏图标/区域

    private static string EnsureAppIconFile()
    {
        string dir = System.IO.Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "ImageResize");
        Directory.CreateDirectory(dir);
        string path = System.IO.Path.Combine(dir, "AppIcon.ico");
        using var resource = typeof(MainWindow).Assembly.GetManifestResourceStream("ImageResize.AppIcon.ico")
            ?? throw new InvalidOperationException("缺少嵌入的应用图标资源");
        string temp = System.IO.Path.Combine(dir, $"AppIcon.{Guid.NewGuid():N}.tmp");
        try
        {
            using (var output = File.Create(temp))
            {
                resource.CopyTo(output);
            }
            try
            {
                File.Move(temp, path, overwrite: true);
            }
            catch
            {
                // 多实例同时启动时目标文件可能被占用；已有可用文件即可继续
                if (!File.Exists(path)) throw;
            }
        }
        finally
        {
            try
            {
                if (File.Exists(temp)) File.Delete(temp);
            }
            catch
            {
                // 清理临时文件失败不影响图标使用
            }
        }
        return path;
    }

    private async Task LoadTitleBarIconAsync()
    {
        try
        {
            string path = EnsureAppIconFile();
            var file = await Windows.Storage.StorageFile.GetFileFromPathAsync(path);
            var bitmap = new BitmapImage();
            using (var stream = await file.OpenReadAsync())
            {
                await bitmap.SetSourceAsync(stream);
            }
            TitleBarIcon.Source = bitmap;
            AppWindow.SetIcon(path);
        }
        catch (Exception ex)
        {
            App.LogError("Icon", ex);
        }
    }

    private void UpdateTitleBarChrome()
    {
        UpdateTitleBarInset();
        UpdateTitleBarPassthrough();
    }

    private void UpdateTitleBarInset()
    {
        try
        {
            double scale = RootGrid.XamlRoot?.RasterizationScale ?? 1.0;
            var bar = AppWindow.TitleBar;
            double left = 16 + bar.LeftInset / scale;
            double right = 16 + bar.RightInset / scale;
            AppTitleBar.Padding = new Thickness(left, 0, right, 0);
        }
        catch
        {
            // 标题栏信息不可用时保持默认内边距
        }
    }

    private void UpdateTitleBarPassthrough()
    {
        try
        {
            if (TitleBarIconHost.ActualWidth <= 0 || TitleBarIconHost.ActualHeight <= 0) return;
            double scale = RootGrid.XamlRoot?.RasterizationScale ?? 1.0;
            var bounds = TitleBarIconHost.TransformToVisual(null).TransformBounds(
                new Rect(0, 0, TitleBarIconHost.ActualWidth, TitleBarIconHost.ActualHeight));
            var rect = new RectInt32(
                (int)Math.Floor(bounds.X * scale),
                (int)Math.Floor(bounds.Y * scale),
                (int)Math.Ceiling(bounds.Width * scale),
                (int)Math.Ceiling(bounds.Height * scale));
            var source = InputNonClientPointerSource.GetForWindowId(AppWindow.Id);
            source.SetRegionRects(NonClientRegionKind.Passthrough, new[] { rect });
        }
        catch
        {
            // 非客户端区域 API 不可用时忽略
        }
    }

    // ---------------------------------------------------------------- 窗口外观

    private void MainWindow_Activated(object sender, WindowActivatedEventArgs args)
    {
        // 非活动窗口：标题栏文字与图标半透明（指南：非活动状态所有标题栏元素淡化）
        AppTitleBar.Opacity = args.WindowActivationState == WindowActivationState.Deactivated ? 0.6 : 1.0;
    }

    private bool RestoreWindowPlacement(double scale, RectInt32 work, OverlappedPresenter? presenter)
    {
        var saved = WindowPlacementStore.Load();
        if (saved is null || saved.Width <= 0 || saved.Height <= 0)
        {
            return false;
        }
        try
        {
            var display = DisplayArea.GetFromPoint(
                new PointInt32(saved.X + 40, saved.Y + 40), DisplayAreaFallback.Nearest);
            var area = display.WorkArea;
            int minW = Math.Min((int)(MinWidthEpx * scale), area.Width);
            int minH = Math.Min((int)(MinHeightEpx * scale), area.Height);
            int w = Math.Clamp(saved.Width, minW, area.Width);
            int h = Math.Clamp(saved.Height, minH, area.Height);
            int x = Math.Clamp(saved.X, area.X, area.X + Math.Max(0, area.Width - w));
            int y = Math.Clamp(saved.Y, area.Y, area.Y + Math.Max(0, area.Height - h));
            AppWindow.MoveAndResize(new RectInt32(x, y, w, h));
            _lastRestoredPlacement = saved with { Maximized = false };
            if (saved.Maximized && presenter is not null)
            {
                presenter.Maximize();
            }
            return true;
        }
        catch
        {
            return false;
        }
    }

    private static void ApplyMinSize(double scale, RectInt32 work, OverlappedPresenter? presenter)
    {
        if (presenter is null) return;
        presenter.PreferredMinimumWidth = Math.Max(1, Math.Min((int)(MinWidthEpx * scale), work.Width));
        presenter.PreferredMinimumHeight = Math.Max(1, Math.Min((int)(MinHeightEpx * scale), work.Height));
    }

    private void XamlRoot_Changed(XamlRoot sender, XamlRootChangedEventArgs args)
    {
        try
        {
            double scale = sender.RasterizationScale;
            if (Math.Abs(scale - _lastScale) < 0.001) return;
            _lastScale = scale;
            EnsureWindowAtLeastMin();
            UpdateTitleBarChrome();
        }
        catch
        {
            // 忽略显示信息不可用
        }
    }

    private void EnsureWindowAtLeastMin()
    {
        try
        {
            var root = (FrameworkElement)Content;
            double scale = root.XamlRoot?.RasterizationScale ?? _lastScale;
            _lastScale = scale;
            var area = DisplayArea.GetFromWindowId(AppWindow.Id, DisplayAreaFallback.Nearest).WorkArea;
            var presenter = AppWindow.Presenter as OverlappedPresenter;
            ApplyMinSize(scale, area, presenter);
            if (presenter?.State == OverlappedPresenterState.Restored)
            {
                var size = AppWindow.Size;
                var pos = AppWindow.Position;
                int minW = Math.Min((int)(MinWidthEpx * scale), area.Width);
                int minH = Math.Min((int)(MinHeightEpx * scale), area.Height);
                if (size.Width < minW || size.Height < minH)
                {
                    int w = Math.Max(size.Width, minW);
                    int h = Math.Max(size.Height, minH);
                    int x = Math.Clamp(pos.X, area.X, area.X + Math.Max(0, area.Width - w));
                    int y = Math.Clamp(pos.Y, area.Y, area.Y + Math.Max(0, area.Height - h));
                    AppWindow.MoveAndResize(new RectInt32(x, y, w, h));
                }
            }
        }
        catch
        {
            // 忽略
        }
    }

    private void AppWindow_Changed(AppWindow sender, AppWindowChangedEventArgs args)
    {
        try
        {
            if (AppWindow.Presenter is OverlappedPresenter presenter &&
                presenter.State == OverlappedPresenterState.Restored)
            {
                var pos = AppWindow.Position;
                var size = AppWindow.Size;
                if (size.Width > 0 && size.Height > 0)
                {
                    _lastRestoredPlacement = new WindowPlacement(pos.X, pos.Y, size.Width, size.Height, false);
                }
            }
            UpdateTitleBarChrome();
        }
        catch
        {
            // 忽略
        }
    }

    private void SaveWindowPlacementOnClose()
    {
        try
        {
            var presenter = AppWindow.Presenter as OverlappedPresenter;
            bool maximized = presenter?.State == OverlappedPresenterState.Maximized;
            WindowPlacement? placement = _lastRestoredPlacement;
            if (placement is null && presenter?.State == OverlappedPresenterState.Restored)
            {
                var pos = AppWindow.Position;
                var size = AppWindow.Size;
                placement = new WindowPlacement(pos.X, pos.Y, size.Width, size.Height, false);
            }
            if (placement is not null)
            {
                WindowPlacementStore.Save(placement with { Maximized = maximized });
            }
        }
        catch
        {
            // 忽略持久化失败
        }
    }

    // ---------------------------------------------------------------- 窗口菜单

    [DllImport("user32.dll")]
    private static extern IntPtr GetSystemMenu(IntPtr hWnd, bool bRevert);

    [DllImport("user32.dll")]
    private static extern int TrackPopupMenuEx(IntPtr hMenu, uint uFlags, int x, int y, IntPtr hwnd, IntPtr lptpm);

    [DllImport("user32.dll")]
    private static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);

    [DllImport("user32.dll")]
    private static extern bool PostMessage(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam);

    [DllImport("user32.dll")]
    private static extern bool SetForegroundWindow(IntPtr hWnd);

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT
    {
        public int Left, Top, Right, Bottom;
    }

    private void TitleBarIconHost_Click(object sender, RoutedEventArgs e)
    {
        try
        {
            IntPtr hwnd = WinRT.Interop.WindowNative.GetWindowHandle(this);
            IntPtr hMenu = GetSystemMenu(hwnd, false);
            if (hMenu == IntPtr.Zero || !GetWindowRect(hwnd, out RECT rect)) return;
            double scale = RootGrid.XamlRoot?.RasterizationScale ?? 1.0;
            var bounds = TitleBarIconHost.TransformToVisual(null).TransformBounds(
                new Rect(0, 0, TitleBarIconHost.ActualWidth, TitleBarIconHost.ActualHeight));
            int x = rect.Left + (int)Math.Round(bounds.X * scale);
            int y = rect.Top + (int)Math.Round((bounds.Y + bounds.Height) * scale);
            SetForegroundWindow(hwnd);
            const uint TPM_RETURNCMD = 0x0100;
            const uint TPM_RIGHTBUTTON = 0x0002;
            int cmd = TrackPopupMenuEx(hMenu, TPM_RETURNCMD | TPM_RIGHTBUTTON, x, y, hwnd, IntPtr.Zero);
            if (cmd != 0)
            {
                PostMessage(hwnd, 0x0112 /* WM_SYSCOMMAND */, (IntPtr)cmd, IntPtr.Zero);
            }
        }
        catch
        {
            // 系统菜单不可用时忽略
        }
    }

    // ---------------------------------------------------------------- 历史记录与标题

    private bool IsDirty => _current is not null && _historyIndex != _savedIndex;

    private void UpdateTitle()
    {
        bool dirty = IsDirty;
        string title;
        if (_current is null)
        {
            title = "图片工具";
        }
        else
        {
            string name = _sourcePath is null ? "未命名" : System.IO.Path.GetFileName(_sourcePath);
            title = $"{name}{(dirty ? " *" : "")} - 图片工具";
        }
        Title = title;
        TitleText.Text = title;
    }

    private void ClearHistory()
    {
        foreach (var bitmap in _history)
        {
            bitmap.Dispose();
        }
        _history.Clear();
        _historyLabels.Clear();
        _historyIndex = -1;
        _savedIndex = -1;
    }

    private void PushHistory(SKBitmap bitmap, string label)
    {
        // 丢弃重做分支
        for (int i = _history.Count - 1; i > _historyIndex; i--)
        {
            _history[i].Dispose();
            _history.RemoveAt(i);
            _historyLabels.RemoveAt(i);
        }
        if (_savedIndex > _historyIndex)
        {
            _savedIndex = -1;
        }

        _history.Add(bitmap);
        _historyLabels.Add(label);
        _historyIndex = _history.Count - 1;

        if (_history.Count > MaxHistory)
        {
            int remove = _history.Count - MaxHistory;
            for (int i = 0; i < remove; i++)
            {
                _history[i].Dispose();
            }
            _history.RemoveRange(0, remove);
            _historyLabels.RemoveRange(0, remove);
            _historyIndex -= remove;
            if (_savedIndex >= 0)
            {
                _savedIndex -= remove;
                if (_savedIndex < 0) _savedIndex = -1;
            }
        }
        UpdateHistoryUi();
    }

    private void UpdateHistoryUi()
    {
        bool enabled = _current is not null && !_busy;
        BtnUndo.IsEnabled = enabled && _historyIndex > 0;
        BtnRedo.IsEnabled = enabled && _historyIndex >= 0 && _historyIndex < _history.Count - 1;
    }

    private async Task UndoRedoAsync(int delta)
    {
        if (_busy || _current is null) return;
        int target = _historyIndex + delta;
        if (target < 0 || target >= _history.Count) return;
        int oldIndex = _historyIndex;
        string opName = delta < 0 ? _historyLabels[oldIndex] : _historyLabels[target];
        SKBitmap next = _history[target];

        SetBusy(true);
        try
        {
            await DisplayBitmapAsync(next);
            _historyIndex = target;
            ResetCropForCurrentImage();
            UpdateTitle();
            UpdateHistoryUi();
            ShowFeedback(
                delta < 0 ? $"已撤销：{opName}" : $"已重做：{opName}",
                $"{next.Width}×{next.Height}",
                InfoBarSeverity.Informational);
        }
        catch (Exception ex)
        {
            App.LogError("UndoRedo", ex);
            ShowFeedback(delta < 0 ? "无法撤销" : "无法重做", "处理图片时出现意外错误，请重试。", InfoBarSeverity.Error);
        }
        finally
        {
            SetBusy(false);
        }
    }

    private void BtnUndo_Click(object sender, RoutedEventArgs e) => _ = UndoRedoAsync(-1);

    private void BtnRedo_Click(object sender, RoutedEventArgs e) => _ = UndoRedoAsync(1);

    // ---------------------------------------------------------------- 加载

    private async void BtnPick_Click(object sender, RoutedEventArgs e) => await PickImageAsync();

    private async Task PickImageAsync()
    {
        if (_busy || _pickerOpen) return;
        if (!await ConfirmDiscardChangesAsync()) return;
        if (_busy || _pickerOpen) return;

        Windows.Storage.StorageFile? file = null;
        _pickerOpen = true;
        try
        {
            var picker = new FileOpenPicker();
            WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
            picker.SuggestedStartLocation = PickerLocationId.PicturesLibrary;
            foreach (var ext in new[] { ".jpg", ".jpeg", ".png", ".webp", ".heic", ".heif" })
            {
                picker.FileTypeFilter.Add(ext);
            }
            file = await picker.PickSingleFileAsync();
        }
        catch (Exception ex)
        {
            App.LogError("OpenPicker", ex);
            ShowFeedback("无法打开文件对话框", "请稍后重试，或直接将图片拖入窗口。", InfoBarSeverity.Error);
            return;
        }
        finally
        {
            _pickerOpen = false;
        }
        if (file is not null)
        {
            await LoadAsync(file.Path, confirmDiscard: false);
            return;
        }
        if (_pendingClose && !_busy && !_dialogOpen && !_saveInProgress)
        {
            _pendingClose = false;
            await RequestCloseAsync();
        }
    }

    private async Task LoadAsync(string path, bool confirmDiscard = true)
    {
        if (_busy) return;
        if (confirmDiscard && !await ConfirmDiscardChangesAsync()) return;

        SetBusy(true);
        HideFeedback();
        InfoText.Text = "加载中…";
        bool loaded = false;
        try
        {
            var img = await Task.Run(() => ImageLoader.Load(path));
            try
            {
                await DisplayBitmapAsync(img.Bitmap);
            }
            catch
            {
                if (!ReferenceEquals(img.Bitmap, _current)) img.Bitmap.Dispose();
                throw;
            }

            // 新图片成为唯一历史起点
            ClearHistory();
            _history.Add(img.Bitmap);
            _historyLabels.Add("打开图片");
            _historyIndex = 0;
            _savedIndex = 0;

            _source = img;
            _sourcePath = path;
            // 加载新图后比例恢复为“自由”
            SelectRatioTag("free");
            CropOverlay.SetAspectRatio(null);
            ResetCropForCurrentImage();
            UpdateTitle();
            loaded = true;
            _preferCropFocus = true;
        }
        catch (Exception ex)
        {
            App.LogError("Load", ex);
            ShowFeedback("无法打开图片", DescribeLoadError(ex), InfoBarSeverity.Error,
                actionLabel: "选择图片", actionAsync: PickImageAsync);
            UpdateInfo();
        }
        finally
        {
            SetBusy(false);
        }
        _ = loaded;
    }

    // ---------------------------------------------------------------- 裁剪 / 缩放 / 旋转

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
            ShowFeedback("无需裁剪", "选框已覆盖完整图片", InfoBarSeverity.Informational);
            return;
        }
        RunImageOp("裁剪", b => ImageOps.Crop(b, fitted));
    }

    private void BtnApplyResize_Click(object sender, RoutedEventArgs e)
    {
        if (_current == null) return;
        int percent = (int)PercentSlider.Value;
        if (percent >= 100)
        {
            ShowFeedback("无需缩放", "比例已是 100%", InfoBarSeverity.Informational);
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

    private async void RunImageOp(string name, Func<SkiaSharp.SKBitmap, SkiaSharp.SKBitmap> op) =>
        await RunImageOpAsync(name, op);

    private async Task<bool> RunImageOpAsync(string name, Func<SkiaSharp.SKBitmap, SkiaSharp.SKBitmap> op)
    {
        var bmp = _current;
        if (bmp == null || _busy) return false;
        SetBusy(true);
        try
        {
            var next = await Task.Run(() => op(bmp));
            if (ReferenceEquals(next, bmp))
            {
                // 无操作时操作直接返回源位图，不能释放或替换它
                ShowFeedback($"{name}完成", $"尺寸未变化（{next.Width}×{next.Height}）", InfoBarSeverity.Informational);
                return false;
            }
            try
            {
                await DisplayBitmapAsync(next);
            }
            catch
            {
                if (!ReferenceEquals(next, bmp) && !ReferenceEquals(next, _current)) next.Dispose();
                throw;
            }
            PushHistory(next, name);
            ResetCropForCurrentImage();
            ShowFeedback($"{name}完成", $"{next.Width}×{next.Height}", InfoBarSeverity.Success);
            return true;
        }
        catch (Exception ex)
        {
            App.LogError(name, ex);
            ShowFeedback($"{name}失败", DescribeOperationError(ex), InfoBarSeverity.Error,
                actionLabel: "重试", actionAsync: async () => { await RunImageOpAsync(name, op); });
            return false;
        }
        finally
        {
            SetBusy(false);
        }
    }

    // ---------------------------------------------------------------- 保存

    private async void BtnSave_Click(object sender, RoutedEventArgs e) => await SaveAsync();

    private async Task<bool> SaveAsync()
    {
        if (_busy || _pickerOpen || _dialogOpen || _saveInProgress) return false;
        _saveInProgress = true;
        try
        {
            return await SaveAsyncCore();
        }
        finally
        {
            _saveInProgress = false;
            if (_pendingClose && !_dialogOpen)
            {
                _pendingClose = false;
                _ = RequestCloseAsync();
            }
        }
    }

    private async Task<bool> SaveAsyncCore()
    {
        var bmp = _current;
        var img = _source;
        if (bmp == null || img == null) return false;

        // 未应用裁剪/缩放时先询问，避免用户误以为选区已保存
        if (_modeTag == "crop" && TryGetPendingCrop(bmp, out PixelRect pendingCrop))
        {
            var dialog = new ContentDialog
            {
                XamlRoot = RootGrid.XamlRoot,
                Title = "裁剪尚未应用",
                Content = "当前选区尚未应用到图片。要应用裁剪后再保存吗？",
                PrimaryButtonText = "应用并保存",
                SecondaryButtonText = "直接保存",
                CloseButtonText = "取消",
                DefaultButton = ContentDialogButton.Primary,
            };
            ContentDialogResult result = await ShowDialogAsync(dialog);
            if (result == ContentDialogResult.None) return false;
            if (result == ContentDialogResult.Primary)
            {
                var rect = pendingCrop;
                if (!await RunImageOpAsync("裁剪", b => ImageOps.Crop(b, rect))) return false;
            }
        }
        else if (_modeTag == "resize" && _resizePending && (int)PercentSlider.Value < 100)
        {
            int percent = (int)PercentSlider.Value;
            var dialog = new ContentDialog
            {
                XamlRoot = RootGrid.XamlRoot,
                Title = "缩放尚未应用",
                Content = $"当前 {percent}% 的缩放尚未应用到图片。要应用缩放后再保存吗？",
                PrimaryButtonText = "应用并保存",
                SecondaryButtonText = "直接保存",
                CloseButtonText = "取消",
                DefaultButton = ContentDialogButton.Primary,
            };
            ContentDialogResult result = await ShowDialogAsync(dialog);
            if (result == ContentDialogResult.None) return false;
            if (result == ContentDialogResult.Primary)
            {
                int p = percent;
                if (!await RunImageOpAsync("缩放", b => ImageOps.ScaleByPercent(b, p))) return false;
            }
        }

        bmp = _current;
        img = _source;
        if (bmp == null || img == null || _busy) return false;

        // 保存保持原格式：HEIF 源无法编码，回退 JPEG
        var (choiceLabel, ext) = img.Format switch
        {
            ImageFormatKind.Png => ("PNG 图片", ".png"),
            ImageFormatKind.Webp => ("WebP 图片", ".webp"),
            _ => ("JPEG 图片", ".jpg"),
        };

        Windows.Storage.StorageFile? file = null;
        _pickerOpen = true;
        try
        {
            var picker = new FileSavePicker();
            WinRT.Interop.InitializeWithWindow.Initialize(picker, WinRT.Interop.WindowNative.GetWindowHandle(this));
            picker.SuggestedStartLocation = PickerLocationId.PicturesLibrary;
            var stem = _sourcePath is null ? "image" : System.IO.Path.GetFileNameWithoutExtension(_sourcePath);
            picker.SuggestedFileName = $"{stem}-edit";
            picker.FileTypeChoices.Add(choiceLabel, new List<string> { ext });
            file = await picker.PickSaveFileAsync();
        }
        catch (Exception ex)
        {
            App.LogError("SavePicker", ex);
            ShowFeedback("无法打开保存对话框", "请稍后重试。", InfoBarSeverity.Error);
            return false;
        }
        finally
        {
            _pickerOpen = false;
        }
        if (file == null) return false;

        SetBusy(true);
        try
        {
            // 恒定压缩率编码：与源图保持相同的每像素字节
            var encoded = await Task.Run(() => ImageEncoder.Encode(
                bmp, img.Format, img.SourceFileBytes,
                (long)img.SourceWidth * img.SourceHeight, img.WebpLossless));
            await File.WriteAllBytesAsync(file.Path, encoded.Bytes);
            _savedIndex = _historyIndex;
            _sourcePath = file.Path;
            UpdateTitle();
            UpdateHistoryUi();
            long kb = (encoded.Bytes.Length + 1023) / 1024;
            ShowFeedback("已保存", $"{file.Name}（{kb} KB）", InfoBarSeverity.Success, filePath: file.Path);
            return true;
        }
        catch (Exception ex)
        {
            App.LogError("Save", ex);
            ShowFeedback("保存失败", DescribeSaveError(ex), InfoBarSeverity.Error,
                actionLabel: "重新保存", actionAsync: async () => { await SaveAsync(); });
            return false;
        }
        finally
        {
            SetBusy(false);
        }
    }

    private bool TryGetPendingCrop(SKBitmap bmp, out PixelRect fitted)
    {
        Rect norm = CropOverlay.CropRectNorm;
        var normRect = new SKRect((float)norm.Left, (float)norm.Top, (float)norm.Right, (float)norm.Bottom);
        var selection = CropMath.PixelSelection(normRect, bmp.Width, bmp.Height);
        fitted = CropMath.ConstrainedRect(_ratioTag, bmp.Width, bmp.Height, selection);
        return !(fitted.Left == 0 && fitted.Top == 0 && fitted.Width == bmp.Width && fitted.Height == bmp.Height);
    }

    private static void RevealInExplorer(string path)
    {
        try
        {
            Process.Start(new ProcessStartInfo
            {
                FileName = "explorer.exe",
                Arguments = $"/select,\"{path}\"",
                UseShellExecute = true,
            });
        }
        catch
        {
            // 打开资源管理器失败不影响保存结果
        }
    }

    // ---------------------------------------------------------------- 关闭确认

    private async Task<ContentDialogResult> ShowDialogAsync(ContentDialog dialog)
    {
        if (_dialogOpen) return ContentDialogResult.None;
        _dialogOpen = true;
        try
        {
            return await dialog.ShowAsync();
        }
        catch (Exception ex)
        {
            App.LogError("Dialog", ex);
            return ContentDialogResult.None;
        }
        finally
        {
            _dialogOpen = false;
        }
    }

    private async Task<bool> ConfirmDiscardChangesAsync()
    {
        if (_current is null || _sourcePath is null || !IsDirty) return true;
        if (_dialogOpen) return false;
        string fileName = System.IO.Path.GetFileName(_sourcePath);
        var dialog = new ContentDialog
        {
            XamlRoot = RootGrid.XamlRoot,
            Title = "要保存更改吗？",
            Content = $"“{fileName}”有尚未保存的更改。",
            PrimaryButtonText = "保存",
            SecondaryButtonText = "不保存",
            CloseButtonText = "取消",
            DefaultButton = ContentDialogButton.Primary,
        };
        ContentDialogResult result = await ShowDialogAsync(dialog);
        if (result == ContentDialogResult.Primary)
        {
            return await SaveAsync();
        }
        return result == ContentDialogResult.Secondary;
    }

    private async void AppWindow_Closing(AppWindow sender, AppWindowClosingEventArgs args)
    {
        if (_forceClose) return;
        args.Cancel = true;
        if (_busy)
        {
            _pendingClose = true;
            return;
        }
        await RequestCloseAsync();
    }

    private async Task RequestCloseAsync()
    {
        if (_busy || _pickerOpen || _saveInProgress)
        {
            _pendingClose = true;
            return;
        }
        if (IsDirty && !await ConfirmDiscardChangesAsync()) return;
        CompleteClose();
    }

    private void CompleteClose()
    {
        if (_disposed)
        {
            Close();
            return;
        }
        _forceClose = true;
        SaveWindowPlacementOnClose();
        DisposeAll();
        Close();
    }

    private void DisposeAll()
    {
        if (_disposed) return;
        _disposed = true;
        _feedbackTimer?.Stop();
        ClearHistory();
        _imageSource?.Dispose();
        _imageSource = null;
        _current = null;
    }

    // ---------------------------------------------------------------- 拖放

    private void CanvasHost_DragOver(object sender, DragEventArgs e)
    {
        e.AcceptedOperation = DataPackageOperation.Copy;
        if (e.DragUIOverride is not null)
        {
            e.DragUIOverride.Caption = "打开图片";
            e.DragUIOverride.IsCaptionVisible = true;
            e.DragUIOverride.IsGlyphVisible = true;
        }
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

    /// <summary>把位图转成 UI 图像源并显示；失败时不改动当前状态。</summary>
    private async Task DisplayBitmapAsync(SKBitmap next)
    {
        var source = await SkiaImageSource.ToImageSourceAsync(next);
        var oldSource = _imageSource;
        _current = next;
        _imageSource = source;
        ImageCtrl.Source = source;
        SyncImageRect();
        oldSource?.Dispose();
    }

    /// <summary>计算位图在画布中的实际显示区域（fitCenter），同步给裁剪覆盖层。</summary>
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
        // 重置选区并恢复“自由”比例
        SelectRatioTag("free");
        CropOverlay.SetAspectRatio(null);
        ResetCropSelection();
    }

    private void RatioSelector_SelectionChanged(SelectorBar sender, SelectorBarSelectionChangedEventArgs args)
    {
        if (sender.SelectedItem is SelectorBarItem item)
        {
            ApplyRatioSelection(item.Tag?.ToString() ?? "free");
        }
    }

    private void RatioItem_Tapped(object sender, TappedRoutedEventArgs e)
    {
        if (sender is SelectorBarItem item && ReferenceEquals(RatioSelector.SelectedItem, item))
        {
            ApplyRatioSelection(item.Tag?.ToString() ?? "free");
        }
    }

    private void ApplyRatioSelection(string tag)
    {
        _ratioTag = tag;
        CropOverlay.SetAspectRatio(RatioValue(tag));
        ResetCropSelection();
    }

    private void SelectRatioTag(string tag)
    {
        _ratioTag = tag;
        SelectorBarItem target = tag switch
        {
            "original" => RatioOriginal,
            "1:1" => Ratio11,
            "4:3" => Ratio43,
            "3:4" => Ratio34,
            "16:9" => Ratio169,
            "9:16" => Ratio916,
            _ => RatioFree,
        };
        if (!ReferenceEquals(RatioSelector.SelectedItem, target))
        {
            RatioSelector.SelectedItem = target;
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
        // 当前：按当前工作图（已应用裁剪/缩放/旋转后的位图）尺寸
        "original" => _current is { Height: > 0 } b ? (double)b.Width / b.Height : null,
        _ => null,
    };

    /// <summary>换图/编辑后重置选区：当前比例需按新工作图重算，其余预设比例不变。</summary>
    private void ResetCropForCurrentImage()
    {
        _resizePending = false;
        if (_ratioTag == "original")
        {
            CropOverlay.SetAspectRatio(RatioValue(_ratioTag));
        }
        ResetCropSelection();
    }

    /// <summary>
    /// 按当前比例预设计算居中的最大整数像素选区，并把同一归一化矩形交给覆盖层，
    /// 保证画布选框、信息栏尺寸与实际裁剪输出完全一致。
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
        if (_current is not null && PercentSlider.IsEnabled)
        {
            _resizePending = true;
        }
        PercentText.Text = $"{(int)PercentSlider.Value}%";
        UpdateInfo();
    }

    private void ModeSelector_SelectionChanged(SelectorBar sender, SelectorBarSelectionChangedEventArgs args)
    {
        if (sender.SelectedItem is SelectorBarItem item)
        {
            _modeTag = item.Tag?.ToString() ?? "crop";
        }
        UpdateModeUi();
    }

    private void SetBusy(bool busy)
    {
        if (busy == _busy) return;
        if (busy && RootGrid.XamlRoot is not null)
        {
            _focusBeforeBusy = FocusManager.GetFocusedElement(RootGrid.XamlRoot);
        }
        _busy = busy;
        BusyRing.IsActive = busy;
        BusyRing.Visibility = busy ? Visibility.Visible : Visibility.Collapsed;
        BtnPick.IsEnabled = !busy;
        UpdateModeUi();
        if (!busy)
        {
            RestoreFocusAfterBusy();
            if (_pendingClose && !_saveInProgress && !_dialogOpen && !_pickerOpen)
            {
                _pendingClose = false;
                _ = RequestCloseAsync();
            }
        }
    }

    private void RestoreFocusAfterBusy()
    {
        var previous = _focusBeforeBusy;
        _focusBeforeBusy = null;
        bool preferCrop = _preferCropFocus;
        _preferCropFocus = false;
        DispatcherQueue.TryEnqueue(() =>
        {
            if (preferCrop && _current is not null && CropOverlay.Visibility == Visibility.Visible &&
                CropOverlay.IsInteractionEnabled)
            {
                CropOverlay.Focus(FocusState.Programmatic);
                return;
            }
            if (previous is Control control && control.IsLoaded && control.IsEnabled &&
                control.Visibility == Visibility.Visible)
            {
                control.Focus(FocusState.Programmatic);
                return;
            }
            if (previous is CropOverlay overlay && overlay.Visibility == Visibility.Visible &&
                overlay.IsInteractionEnabled)
            {
                overlay.Focus(FocusState.Programmatic);
                return;
            }
            if (_current is null)
            {
                BtnPick.Focus(FocusState.Programmatic);
            }
        });
    }

    private void UpdateModeUi()
    {
        bool has = _current != null;
        bool cropMode = _modeTag == "crop";
        bool resizeMode = _modeTag == "resize";
        bool rotateMode = _modeTag == "rotate";
        bool enabled = has && !_busy;

        EmptyState.Visibility = has ? Visibility.Collapsed : Visibility.Visible;
        BottomPanel.MaxWidth = has ? PanelMaxWidth : PanelEmptyMaxWidth;
        EditorArea.Visibility = has ? Visibility.Visible : Visibility.Collapsed;
        CropOverlay.Visibility = has && cropMode ? Visibility.Visible : Visibility.Collapsed;
        CropControls.Visibility = has && cropMode ? Visibility.Visible : Visibility.Collapsed;
        ResizeControls.Visibility = has && resizeMode ? Visibility.Visible : Visibility.Collapsed;
        RotateControls.Visibility = has && rotateMode ? Visibility.Visible : Visibility.Collapsed;

        // 单状态仅保留一个强调按钮：无图强调“选择图片”，有图强调“保存”
        BtnPick.Style = (Style)Application.Current.Resources[has ? "PanelButtonStyle" : "PanelAccentButtonStyle"];
        BtnSave.Style = (Style)Application.Current.Resources[has ? "PanelAccentButtonStyle" : "PanelButtonStyle"];

        // 无图/忙碌时禁用模式切换，避免无反馈的无效操作
        ModeSelector.IsEnabled = enabled;
        BtnUndo.Visibility = has ? Visibility.Visible : Visibility.Collapsed;
        BtnRedo.Visibility = has ? Visibility.Visible : Visibility.Collapsed;
        UpdateHistoryUi();

        CropOverlay.IsHitTestVisible = enabled && cropMode;
        CropOverlay.IsInteractionEnabled = enabled && cropMode;
        CropOverlay.IsTabStop = has && cropMode && !_busy;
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
        RatioSelector.IsEnabled = enabled;
        UpdateInfo();
        UpdateTitle();
    }

    private void UpdateInfo()
    {
        var bmp = _current;
        var img = _source;
        if (bmp == null || img == null)
        {
            InfoText.Text = "请选择一张图片开始";
            ToolTipService.SetToolTip(InfoText, null);
            return;
        }
        string label = FormatLabel(img);
        if (_modeTag == "crop")
        {
            Rect n = CropOverlay.CropRectNorm;
            var normRect = new SKRect((float)n.Left, (float)n.Top, (float)n.Right, (float)n.Bottom);
            var selection = CropMath.PixelSelection(normRect, bmp.Width, bmp.Height);
            var fitted = CropMath.ConstrainedRect(_ratioTag, bmp.Width, bmp.Height, selection);
            InfoText.Text = $"选区 {fitted.Width}×{fitted.Height} · 当前 {bmp.Width}×{bmp.Height}" +
                            $" · 源图 {img.SourceWidth}×{img.SourceHeight} {label}";
        }
        else if (_modeTag == "rotate")
        {
            InfoText.Text = $"当前 {bmp.Width}×{bmp.Height}" +
                            $" · 源图 {img.SourceWidth}×{img.SourceHeight} {label}";
        }
        else
        {
            int p = (int)PercentSlider.Value;
            int tw = ImageMath.TargetSize(bmp.Width, p);
            int th = ImageMath.TargetSize(bmp.Height, p);
            InfoText.Text = $"{p}%：{bmp.Width}×{bmp.Height} → {tw}×{th}" +
                            $" · 源图 {img.SourceWidth}×{img.SourceHeight} {label}";
        }
        ToolTipService.SetToolTip(InfoText, InfoText.Text);
    }

    private static string FormatLabel(LoadedImage img) => img.Format switch
    {
        ImageFormatKind.Jpeg => "JPEG",
        ImageFormatKind.Png => "PNG",
        ImageFormatKind.Webp => img.WebpLossless ? "WebP（无损）" : "WebP",
        ImageFormatKind.Heif => "HEIF→JPEG",
        _ => "JPEG",
    };

    // ---------------------------------------------------------------- 反馈

    /// <summary>
    /// 使用标准 InfoBar 显示反馈：错误保留并可由用户关闭；成功/信息约 4 秒后自动消失。
    /// 可通过 actionLabel/actionAsync 提供重试/选择图片等后续动作，或通过 filePath 提供“在文件夹中显示”。
    /// </summary>
    private void ShowFeedback(
        string title,
        string message,
        InfoBarSeverity severity,
        string? actionLabel = null,
        Func<Task>? actionAsync = null,
        string? filePath = null)
    {
        FeedbackBar.Title = title;
        FeedbackBar.Message = message;
        FeedbackBar.Severity = severity;
        if (actionLabel is not null && actionAsync is not null)
        {
            string label = actionLabel;
            var handler = actionAsync;
            var action = new Button
            {
                Content = label,
                Style = (Style)Application.Current.Resources["PanelButtonStyle"],
            };
            action.Click += async (_, _) =>
            {
                FeedbackBar.IsOpen = false;
                await handler();
            };
            FeedbackBar.ActionButton = action;
        }
        else if (filePath is not null)
        {
            string path = filePath;
            var action = new Button
            {
                Content = "在文件夹中显示",
                Style = (Style)Application.Current.Resources["PanelButtonStyle"],
            };
            action.Click += (_, _) =>
            {
                FeedbackBar.IsOpen = false;
                RevealInExplorer(path);
            };
            FeedbackBar.ActionButton = action;
        }
        else
        {
            FeedbackBar.ActionButton = null;
        }
        FeedbackBar.IsOpen = true;

        _feedbackTimer?.Stop();
        if (severity == InfoBarSeverity.Error) return;

        if (_feedbackTimer is null)
        {
            _feedbackTimer = DispatcherQueue.CreateTimer();
            _feedbackTimer.IsRepeating = false;
            _feedbackTimer.Tick += (_, _) => FeedbackBar.IsOpen = false;
        }
        _feedbackTimer.Interval = TimeSpan.FromSeconds(4);
        _feedbackTimer.Start();
    }

    private void HideFeedback()
    {
        _feedbackTimer?.Stop();
        FeedbackBar.IsOpen = false;
    }

    private static string DescribeLoadError(Exception ex) => ex switch
    {
        FileNotFoundException or DirectoryNotFoundException =>
            "找不到文件，可能已被移动或删除。",
        UnauthorizedAccessException =>
            "没有权限读取这个文件。",
        IOException =>
            "读取文件出错，可能被其他程序占用。",
        OutOfMemoryException =>
            "图片太大，内存不足。",
        _ when ex.Message.Contains("无法解析图片") || ex.Message.Contains("解码失败") =>
            "文件可能已损坏或格式不受支持。",
        _ =>
            "请确认文件没有损坏，或换一张图片。",
    };

    private static string DescribeOperationError(Exception ex) => ex switch
    {
        OutOfMemoryException => "图片太大，内存不足。",
        IOException => "读写图片数据出错，请重试。",
        _ => "处理图片时出现意外错误，请重试。",
    };

    private static string DescribeSaveError(Exception ex) => ex switch
    {
        FileNotFoundException or DirectoryNotFoundException => "保存位置不存在，请选择其他文件夹。",
        UnauthorizedAccessException => "没有权限写入该位置，请选择其他文件夹。",
        IOException => "文件可能被占用或磁盘空间不足。",
        _ => "保存时出现意外错误，请重试。",
    };

    // ---------------------------------------------------------------- 快捷键

    private void OpenAccelerator_Invoked(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        _ = PickImageAsync();
    }

    private void SaveAccelerator_Invoked(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        if (!_busy) _ = SaveAsync();
    }

    private void UndoAccelerator_Invoked(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        _ = UndoRedoAsync(-1);
    }

    private void RedoAccelerator_Invoked(KeyboardAccelerator sender, KeyboardAcceleratorInvokedEventArgs args)
    {
        args.Handled = true;
        _ = UndoRedoAsync(1);
    }
}
