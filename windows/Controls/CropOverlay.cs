using Microsoft.UI.Input;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Automation;
using Microsoft.UI.Xaml.Automation.Peers;
using Microsoft.UI.Xaml.Controls;
using Microsoft.UI.Xaml.Input;
using Microsoft.UI.Xaml.Media;
using Microsoft.UI.Xaml.Shapes;
using Windows.Foundation;
using Windows.System;
using Windows.UI.Core;

namespace ImageResize.Controls;

/// <summary>
/// 裁剪选框覆盖层（移植自参考应用 CropOverlayView）。
/// 在 ImageRect（图片显示区，控件坐标）内维护归一化到 [0,1] 的选框，
/// 与位图实际尺寸解耦。
/// 手势：拖动四角缩放选框；在选框内拖动整体移动；在选框外按下并拖动重新框选。
/// 可锁定像素宽高比（1:1 / 4:3 / 16:9 等），锁定后四角拖动与重新框选都保持比例。
/// 覆盖层画在照片上，配色固定不随深浅色主题（白框 + 深色描边 + 三分网格）。
/// </summary>
public sealed class CropOverlay : Grid
{
    private enum DragMode { None, Move, Tl, Tr, Bl, Br, New }

    private const double MinSizePx = 48;      // 最小选区（逻辑像素）
    private const double CornerLenPx = 24;    // 角手柄长度（4px 标尺）
    private const double CornerHitRadius = 20;// 角命中半径（40px 触控目标）
    private const double KeyboardStepPx = 4;  // 方向键步进（逻辑像素）
    private const double KeyboardLargeStepPx = 16;

    private Rect _imageRect = Rect.Empty;     // 图片显示区，控件坐标；Empty 表示没有图片
    private Rect _cropNorm = new(0, 0, 1, 1); // 归一化选框：X=left, Y=top
    private Rect _dragStartNorm;
    private Point _downPoint;
    private Point _moveOffset;
    private DragMode _mode = DragMode.None;

    /// <summary>锁定的像素宽高比（宽/高）；null 表示自由剪裁。</summary>
    private double? _aspectRatio;

    private bool HasImage => !_imageRect.IsEmpty && _imageRect.Width > 0 && _imageRect.Height > 0;

    /// <summary>是否允许用户交互（忙碌/非裁剪模式时可禁用键盘与指针操作）。</summary>
    public bool IsInteractionEnabled { get; set; } = true;

    /// <summary>选框变化回调（归一化坐标）。</summary>
    public event Action<Rect>? CropChanged;

    private readonly Canvas _canvas = new();
    private readonly Rectangle[] _dims = new Rectangle[4];      // 上/下/左/右压暗块
    private readonly Line[] _gridLines = new Line[4];           // 三分辅助线：竖×2 + 横×2
    private readonly Rectangle _frameShadow = new();            // 白框下的深色描边
    private readonly Rectangle _frame = new();
    private readonly Rectangle _focusOuter = new();             // 键盘焦点外圈（深色垫层）
    private readonly Rectangle _focusInner = new();             // 键盘焦点内圈（白色虚线）
    private readonly Polyline[] _corners = new Polyline[8];     // 0..3 深色垫层，4..7 白色 L 手柄

    private readonly InputSystemCursor _cursorArrow = InputSystemCursor.Create(InputSystemCursorShape.Arrow);
    private readonly InputSystemCursor _cursorCross = InputSystemCursor.Create(InputSystemCursorShape.Cross);
    private readonly InputSystemCursor _cursorMove = InputSystemCursor.Create(InputSystemCursorShape.SizeAll);
    private readonly InputSystemCursor _cursorNwse = InputSystemCursor.Create(InputSystemCursorShape.SizeNorthwestSoutheast);
    private readonly InputSystemCursor _cursorNesw = InputSystemCursor.Create(InputSystemCursorShape.SizeNortheastSouthwest);

    private static readonly SolidColorBrush DimBrush =
        new(Microsoft.UI.ColorHelper.FromArgb(0xB3, 0x00, 0x00, 0x00));
    private static readonly SolidColorBrush FrameBrush =
        new(Microsoft.UI.ColorHelper.FromArgb(0xFF, 0xFF, 0xFF, 0xFF));
    private static readonly SolidColorBrush FrameShadowBrush =
        new(Microsoft.UI.ColorHelper.FromArgb(0x59, 0x00, 0x00, 0x00));
    private static readonly SolidColorBrush GridBrush =
        new(Microsoft.UI.ColorHelper.FromArgb(0x59, 0xFF, 0xFF, 0xFF));

    public CropOverlay()
    {
        // Grid 需要显式背景才会命中整块区域的指针事件
        Background = new SolidColorBrush(Microsoft.UI.Colors.Transparent);

        for (int i = 0; i < _dims.Length; i++)
        {
            _dims[i] = new Rectangle { Fill = DimBrush };
            _canvas.Children.Add(_dims[i]);
        }
        for (int i = 0; i < _gridLines.Length; i++)
        {
            _gridLines[i] = new Line { Stroke = GridBrush, StrokeThickness = 0.75 };
            _canvas.Children.Add(_gridLines[i]);
        }
        _frameShadow.Stroke = FrameShadowBrush;
        _frameShadow.StrokeThickness = 4;
        _canvas.Children.Add(_frameShadow);
        _frame.Stroke = FrameBrush;
        _frame.StrokeThickness = 1.5;
        _canvas.Children.Add(_frame);

        _focusOuter.Stroke = FrameShadowBrush;
        _focusOuter.StrokeThickness = 4;
        _focusOuter.Visibility = Visibility.Collapsed;
        _canvas.Children.Add(_focusOuter);
        _focusInner.Stroke = FrameBrush;
        _focusInner.StrokeThickness = 2;
        _focusInner.StrokeDashArray = new DoubleCollection { 4, 2 };
        _focusInner.Visibility = Visibility.Collapsed;
        _canvas.Children.Add(_focusInner);

        for (int i = 0; i < _corners.Length; i++)
        {
            bool shadow = i < 4;
            _corners[i] = new Polyline
            {
                Stroke = shadow ? FrameShadowBrush : FrameBrush,
                StrokeThickness = shadow ? 6 : 3,
                StrokeStartLineCap = PenLineCap.Round,
                StrokeEndLineCap = PenLineCap.Round,
            };
            _canvas.Children.Add(_corners[i]);
        }
        Children.Add(_canvas);

        // WinUI3 的指针事件是路由事件（无 OnXxx 虚方法重写），改用订阅
        PointerPressed += OnPointerPressed;
        PointerMoved += OnPointerMoved;
        PointerReleased += OnPointerReleased;
        PointerCanceled += OnPointerCanceled;
        PointerExited += OnPointerExited;
        KeyDown += OnKeyDown;

        // 键盘可达：聚焦后可用方向键移动选区、Shift+方向键调整选区大小
        // 不使用系统整块画布焦点框，改为在选区周围绘制键盘焦点环
        IsTabStop = true;
        UseSystemFocusVisuals = false;
        GotFocus += (_, _) => Render();
        LostFocus += (_, _) => Render();
        AutomationProperties.SetName(this, "裁剪选区");
        AutomationProperties.SetHelpText(this, "方向键移动选区，按住 Shift 加方向键调整选区大小，按住 Ctrl 使用更大步进");
        ProtectedCursor = _cursorArrow;
    }

    protected override AutomationPeer OnCreateAutomationPeer() => new CropOverlayAutomationPeer(this);

    private sealed class CropOverlayAutomationPeer : FrameworkElementAutomationPeer
    {
        public CropOverlayAutomationPeer(CropOverlay owner) : base(owner) { }

        protected override string GetClassNameCore() => "CropOverlay";

        protected override AutomationControlType GetAutomationControlTypeCore() => AutomationControlType.Custom;

        protected override string GetNameCore()
        {
            string name = base.GetNameCore();
            return string.IsNullOrEmpty(name) ? "裁剪选区" : name;
        }

        protected override string GetHelpTextCore() =>
            "方向键移动选区，按住 Shift 加方向键调整选区大小，按住 Ctrl 使用更大步进";
    }

    /// <summary>更新图片显示区域；传 null 表示没有图片。</summary>
    public void SetImageRect(Rect? rect)
    {
        _imageRect = rect ?? Rect.Empty;
        Render();
    }

    /// <summary>选框重置为全图；锁定比例时为该比例下能放下的最大选框。</summary>
    public void ResetToFull()
    {
        _cropNorm = new Rect(0, 0, 1, 1);
        if (_aspectRatio is double ratio && HasImage)
        {
            FitSelectionToAspect(ratio);
        }
        Render();
        NotifyChanged();
    }

    /// <summary>当前选框（归一化坐标）。</summary>
    public Rect CropRectNorm => _cropNorm;

    /// <summary>直接设置归一化选框（会裁剪到 [0,1] 内），并重绘与通知。</summary>
    public void SetCropRect(Rect norm)
    {
        double left = Math.Clamp(norm.X, 0, 1);
        double top = Math.Clamp(norm.Y, 0, 1);
        double width = Math.Clamp(norm.Width, 0, 1 - left);
        double height = Math.Clamp(norm.Height, 0, 1 - top);
        _cropNorm = new Rect(left, top, width, height);
        Render();
        NotifyChanged();
    }

    /// <summary>
    /// 设置像素宽高比（宽/高），传 null 恢复自由剪裁。
    /// 非空时立即把选框调整为图片内该比例能放下的最大选框（保持中心）。
    /// </summary>
    public void SetAspectRatio(double? pixelRatio)
    {
        double? value = pixelRatio is > 0 ? pixelRatio : null;
        if (_aspectRatio == value) return;
        _aspectRatio = value;
        if (_aspectRatio is double ratio && HasImage)
        {
            FitSelectionToAspect(ratio);
            Render();
            NotifyChanged();
        }
    }

    // ---------------------------------------------------------------- 绘制

    private void Render()
    {
        bool noImage = _imageRect.IsEmpty || _imageRect.Width <= 0 || _imageRect.Height <= 0;
        _canvas.Visibility = noImage ? Visibility.Collapsed : Visibility.Visible;
        if (noImage) return;

        Rect c = PixelRect();

        // 压暗选框外区域（上、下、左、右四块）
        LayoutDim(_dims[0], _imageRect.X, _imageRect.Y, _imageRect.Width, c.Top - _imageRect.Y);
        LayoutDim(_dims[1], _imageRect.X, c.Bottom, _imageRect.Width, _imageRect.Bottom - c.Bottom);
        LayoutDim(_dims[2], _imageRect.X, c.Top, c.X - _imageRect.X, c.Height);
        LayoutDim(_dims[3], c.Right, c.Top, _imageRect.Right - c.Right, c.Height);

        // 三分辅助线
        LayoutLine(_gridLines[0], c.X + c.Width / 3, c.Top, c.X + c.Width / 3, c.Bottom);
        LayoutLine(_gridLines[1], c.X + c.Width * 2 / 3, c.Top, c.X + c.Width * 2 / 3, c.Bottom);
        LayoutLine(_gridLines[2], c.X, c.Top + c.Height / 3, c.Right, c.Top + c.Height / 3);
        LayoutLine(_gridLines[3], c.X, c.Top + c.Height * 2 / 3, c.Right, c.Top + c.Height * 2 / 3);

        // 边框与四角手柄（先深色描边，再叠白线）
        LayoutRect(_frameShadow, c);
        LayoutRect(_frame, c);

        // 键盘焦点环：键盘/程序聚焦时显示在选区外侧（指针点击不显示）
        bool keyboardFocus = FocusState is FocusState.Keyboard or FocusState.Programmatic;
        _focusOuter.Visibility = keyboardFocus ? Visibility.Visible : Visibility.Collapsed;
        _focusInner.Visibility = keyboardFocus ? Visibility.Visible : Visibility.Collapsed;
        if (keyboardFocus)
        {
            Rect focusRect = new(c.X - 4, c.Y - 4, c.Width + 8, c.Height + 8);
            LayoutRect(_focusOuter, focusRect);
            LayoutRect(_focusInner, focusRect);
        }

        LayoutCorner(_corners[0], c, left: true, top: true);
        LayoutCorner(_corners[1], c, left: false, top: true);
        LayoutCorner(_corners[2], c, left: true, top: false);
        LayoutCorner(_corners[3], c, left: false, top: false);
        LayoutCorner(_corners[4], c, left: true, top: true);
        LayoutCorner(_corners[5], c, left: false, top: true);
        LayoutCorner(_corners[6], c, left: true, top: false);
        LayoutCorner(_corners[7], c, left: false, top: false);
    }

    private void LayoutDim(Rectangle r, double x, double y, double w, double h)
    {
        if (w <= 0 || h <= 0)
        {
            r.Visibility = Visibility.Collapsed;
            return;
        }
        LayoutRect(r, new Rect(x, y, w, h));
    }

    private void LayoutRect(Rectangle r, Rect rect)
    {
        r.Visibility = Visibility.Visible;
        Canvas.SetLeft(r, rect.X);
        Canvas.SetTop(r, rect.Y);
        r.Width = rect.Width;
        r.Height = rect.Height;
    }

    private void LayoutLine(Line line, double x1, double y1, double x2, double y2)
    {
        line.Visibility = Visibility.Visible;
        line.X1 = x1; line.Y1 = y1; line.X2 = x2; line.Y2 = y2;
    }

    private void LayoutCorner(Polyline corner, Rect c, bool left, bool top)
    {
        double x = left ? c.Left : c.Right;
        double y = top ? c.Top : c.Bottom;
        double dx = left ? CornerLenPx : -CornerLenPx;
        double dy = top ? CornerLenPx : -CornerLenPx;
        corner.Visibility = Visibility.Visible;
        corner.Points = new PointCollection
        {
            // 角点必须在中间：横臂 → 角 → 竖臂，否则会连出斜边
            new(x + dx, y),
            new(x, y),
            new(x, y + dy),
        };
    }

    // ---------------------------------------------------------------- 手势

    private void OnPointerPressed(object sender, PointerRoutedEventArgs e)
    {
        if (!IsInteractionEnabled || _imageRect.IsEmpty || _imageRect.Width <= 0 || _imageRect.Height <= 0)
        {
            return;
        }
        Point p = e.GetCurrentPoint(this).Position;
        Focus(FocusState.Pointer);
        Render();
        BeginDrag(p);
        UpdateHoverCursor(p, dragging: true);
        CapturePointer(e.Pointer);
        e.Handled = true;
    }

    private void OnPointerMoved(object sender, PointerRoutedEventArgs e)
    {
        Point p = e.GetCurrentPoint(this).Position;
        if (_mode == DragMode.None)
        {
            if (IsInteractionEnabled) UpdateHoverCursor(p, dragging: false);
            return;
        }
        DragTo(p);
        Render();
        NotifyChanged();
        e.Handled = true;
    }

    private void OnPointerExited(object sender, PointerRoutedEventArgs e)
    {
        if (_mode == DragMode.None)
        {
            ProtectedCursor = _cursorArrow;
        }
    }

    private void OnPointerReleased(object sender, PointerRoutedEventArgs e)
    {
        EndDrag();
        ReleasePointerCapture(e.Pointer);
        e.Handled = true;
    }

    private void OnPointerCanceled(object sender, PointerRoutedEventArgs e)
    {
        EndDrag();
        ReleasePointerCapture(e.Pointer);
        ProtectedCursor = _cursorArrow;
        e.Handled = true;
    }

    /// <summary>根据指针位置更新光标，给角手柄/选区移动/空白框选提供可发现的操作提示。</summary>
    private void UpdateHoverCursor(Point p, bool dragging)
    {
        if (!HasImage)
        {
            ProtectedCursor = _cursorArrow;
            return;
        }
        Rect c = PixelRect();
        DragMode corner = HitCorner(p, c);
        if (corner is DragMode.Tl or DragMode.Br)
        {
            ProtectedCursor = _cursorNwse;
        }
        else if (corner is DragMode.Tr or DragMode.Bl)
        {
            ProtectedCursor = _cursorNesw;
        }
        else if (c.Contains(p) || dragging)
        {
            ProtectedCursor = _cursorMove;
        }
        else
        {
            ProtectedCursor = _cursorCross;
        }
    }

    // ---------------------------------------------------------------- 键盘操作

    private void OnKeyDown(object sender, KeyRoutedEventArgs e)
    {
        if (!IsInteractionEnabled || !HasImage || _mode != DragMode.None)
        {
            return;
        }
        double dx = 0, dy = 0;
        bool useLargeStep = IsKeyDown(VirtualKey.Control);
        double step = useLargeStep ? KeyboardLargeStepPx : KeyboardStepPx;
        switch (e.Key)
        {
            case VirtualKey.Left: dx = -step; break;
            case VirtualKey.Right: dx = step; break;
            case VirtualKey.Up: dy = -step; break;
            case VirtualKey.Down: dy = step; break;
            default: return;
        }

        double normDx = dx / _imageRect.Width;
        double normDy = dy / _imageRect.Height;
        if (IsKeyDown(VirtualKey.Shift))
        {
            ResizeByKeyboard(normDx, normDy);
        }
        else
        {
            MoveByKeyboard(normDx, normDy);
        }
        Render();
        NotifyChanged();
        e.Handled = true;
    }

    private static bool IsKeyDown(VirtualKey key) =>
        (InputKeyboardSource.GetKeyStateForCurrentThread(key) & CoreVirtualKeyStates.Down) != 0;

    private void MoveByKeyboard(double dx, double dy)
    {
        if (!HasImage) return;
        double x = Math.Clamp(_cropNorm.X + dx, 0, Math.Max(0, 1 - _cropNorm.Width));
        double y = Math.Clamp(_cropNorm.Y + dy, 0, Math.Max(0, 1 - _cropNorm.Height));
        _cropNorm = new Rect(x, y, _cropNorm.Width, _cropNorm.Height);
    }

    private void ResizeByKeyboard(double dx, double dy)
    {
        if (!HasImage) return;
        double minW = Math.Clamp(MinSizePx / _imageRect.Width, 0, 1);
        double minH = Math.Clamp(MinSizePx / _imageRect.Height, 0, 1);
        double maxW = 1 - _cropNorm.X;
        double maxH = 1 - _cropNorm.Y;

        if (_aspectRatio is double ratio && ratio > 0)
        {
            double normRatio = ratio * _imageRect.Height / _imageRect.Width;
            double minRatioW = Math.Min(1, Math.Max(minW, minH * normRatio));
            double maxRatioW = Math.Min(maxW, maxH * normRatio);
            double low = Math.Min(minRatioW, maxRatioW);
            double targetW = _cropNorm.Width + dx + dy * normRatio;
            double newW = Math.Clamp(targetW, low, maxRatioW);
            _cropNorm = new Rect(_cropNorm.X, _cropNorm.Y, newW, newW / normRatio);
        }
        else
        {
            double lowW = Math.Min(minW, maxW);
            double lowH = Math.Min(minH, maxH);
            double newW = Math.Clamp(_cropNorm.Width + dx, lowW, maxW);
            double newH = Math.Clamp(_cropNorm.Height + dy, lowH, maxH);
            _cropNorm = new Rect(_cropNorm.X, _cropNorm.Y, newW, newH);
        }
    }

    private void BeginDrag(Point p)
    {
        _downPoint = p;
        _dragStartNorm = _cropNorm;
        Rect c = PixelRect();

        DragMode corner = HitCorner(p, c);
        if (corner != DragMode.None)
        {
            _mode = corner;
            return;
        }
        if (c.Contains(p))
        {
            _mode = DragMode.Move;
            _moveOffset = new Point(p.X - c.X, p.Y - c.Y);
            return;
        }
        _mode = DragMode.New;
        double x = NormX(p.X), y = NormY(p.Y);
        _cropNorm = new Rect(x, y, 0, 0);
    }

    private void DragTo(Point p)
    {
        double sMinW = Math.Clamp(MinSizePx / _imageRect.Width, 0, 1);
        double sMinH = Math.Clamp(MinSizePx / _imageRect.Height, 0, 1);
        bool locked = _aspectRatio is double ratio && ratio > 0;
        double normRatio = locked
            ? _aspectRatio!.Value * _imageRect.Height / _imageRect.Width
            : 1;

        switch (_mode)
        {
            case DragMode.Move:
            {
                double dx = (p.X - _downPoint.X) / _imageRect.Width;
                double dy = (p.Y - _downPoint.Y) / _imageRect.Height;
                Rect s = _dragStartNorm;
                double left = Math.Clamp(s.X + dx, 0, 1 - s.Width);
                double top = Math.Clamp(s.Y + dy, 0, 1 - s.Height);
                _cropNorm = new Rect(left, top, s.Width, s.Height);
                break;
            }
            case DragMode.Tl:
            case DragMode.Tr:
            case DragMode.Bl:
            case DragMode.Br:
                if (locked)
                {
                    DragCornerLocked(p, _mode, normRatio, sMinW, sMinH);
                }
                else
                {
                    DragCornerFree(p, _mode, sMinW, sMinH);
                }
                break;
            case DragMode.New:
                if (locked)
                {
                    DragNewLocked(p, normRatio);
                }
                else
                {
                    double x0 = NormX(_downPoint.X), y0 = NormY(_downPoint.Y);
                    double x1 = NormX(p.X), y1 = NormY(p.Y);
                    _cropNorm = FromEdges(
                        Math.Min(x0, x1), Math.Min(y0, y1),
                        Math.Max(x0, x1), Math.Max(y0, y1));
                }
                break;
        }
    }

    /// <summary>自由比例：拖动四角，只改变靠近指针的两条边。</summary>
    private void DragCornerFree(Point p, DragMode mode, double minW, double minH)
    {
        double nx = NormX(p.X), ny = NormY(p.Y);
        switch (mode)
        {
            case DragMode.Tl:
                _cropNorm = FromEdges(
                    Math.Clamp(nx, 0, Math.Max(0, _dragStartNorm.Right - minW)),
                    Math.Clamp(ny, 0, Math.Max(0, _dragStartNorm.Bottom - minH)),
                    _dragStartNorm.Right, _dragStartNorm.Bottom);
                break;
            case DragMode.Tr:
                _cropNorm = FromEdges(
                    _dragStartNorm.X,
                    Math.Clamp(ny, 0, Math.Max(0, _dragStartNorm.Bottom - minH)),
                    Math.Clamp(nx, Math.Min(1, _dragStartNorm.X + minW), 1),
                    _dragStartNorm.Bottom);
                break;
            case DragMode.Bl:
                _cropNorm = FromEdges(
                    Math.Clamp(nx, 0, Math.Max(0, _dragStartNorm.Right - minW)),
                    _dragStartNorm.Y,
                    _dragStartNorm.Right,
                    Math.Clamp(ny, Math.Min(1, _dragStartNorm.Y + minH), 1));
                break;
            case DragMode.Br:
                _cropNorm = FromEdges(
                    _dragStartNorm.X, _dragStartNorm.Y,
                    Math.Clamp(nx, Math.Min(1, _dragStartNorm.X + minW), 1),
                    Math.Clamp(ny, Math.Min(1, _dragStartNorm.Y + minH), 1));
                break;
        }
    }

    /// <summary>锁定比例：以对角为锚点，宽高同步变化，取水平/垂直拖动的较大者。</summary>
    private void DragCornerLocked(Point p, DragMode mode, double normRatio, double minW, double minH)
    {
        bool left = mode is DragMode.Tl or DragMode.Bl;
        bool top = mode is DragMode.Tl or DragMode.Tr;
        double anchorX = left ? _dragStartNorm.Right : _dragStartNorm.X;
        double anchorY = top ? _dragStartNorm.Bottom : _dragStartNorm.Y;
        double dirX = left ? -1 : 1;
        double dirY = top ? -1 : 1;

        double dx = Math.Abs(NormX(p.X) - anchorX);
        double dy = Math.Abs(NormY(p.Y) - anchorY);
        double w = ClampAspectWidth(
            Math.Max(dx, dy * normRatio), anchorX, anchorY, dirX, dirY, normRatio, minW, minH);
        double h = w / normRatio;
        double x0 = dirX > 0 ? anchorX : anchorX - w;
        double y0 = dirY > 0 ? anchorY : anchorY - h;
        _cropNorm = FromEdges(x0, y0, x0 + w, y0 + h);
    }

    /// <summary>锁定比例：从按下点向外框选，方向随指针所在象限。</summary>
    private void DragNewLocked(Point p, double normRatio)
    {
        double anchorX = NormX(_downPoint.X), anchorY = NormY(_downPoint.Y);
        double px = NormX(p.X), py = NormY(p.Y);
        double dirX = px >= anchorX ? 1 : -1;
        double dirY = py >= anchorY ? 1 : -1;
        double w = ClampAspectWidth(
            Math.Max(Math.Abs(px - anchorX), Math.Abs(py - anchorY) * normRatio),
            anchorX, anchorY, dirX, dirY, normRatio, 0, 0);
        double h = w / normRatio;
        double x0 = dirX > 0 ? anchorX : anchorX - w;
        double y0 = dirY > 0 ? anchorY : anchorY - h;
        _cropNorm = FromEdges(x0, y0, x0 + w, y0 + h);
    }

    /// <summary>把宽度限制在锚点到图片边界之间，并满足最小尺寸。</summary>
    private static double ClampAspectWidth(
        double width, double anchorX, double anchorY,
        double dirX, double dirY, double normRatio, double minW, double minH)
    {
        double availW = dirX > 0 ? 1 - anchorX : anchorX;
        double availH = dirY > 0 ? 1 - anchorY : anchorY;
        double maxW = Math.Max(0, Math.Min(availW, availH * normRatio));
        double minAllowed = Math.Min(Math.Min(1, Math.Max(minW, minH * normRatio)), maxW);
        return Math.Clamp(width, minAllowed, maxW);
    }

    private void EndDrag()
    {
        if (_mode == DragMode.New)
        {
            double minW = Math.Clamp(MinSizePx / Math.Max(_imageRect.Width, 1), 0, 1);
            double minH = Math.Clamp(MinSizePx / Math.Max(_imageRect.Height, 1), 0, 1);
            bool tooSmall;
            if (_aspectRatio is double ratio && ratio > 0)
            {
                double normRatio = ratio * _imageRect.Height / _imageRect.Width;
                double minRatioW = Math.Min(1, Math.Max(minW, minH * normRatio));
                tooSmall = _cropNorm.Width < minRatioW;
            }
            else
            {
                tooSmall = _cropNorm.Width < minW || _cropNorm.Height < minH;
            }
            if (tooSmall)
            {
                // 点击空白或拖动距离过小：恢复原选框
                _cropNorm = _dragStartNorm;
                Render();
                NotifyChanged();
            }
        }
        _mode = DragMode.None;
    }

    private DragMode HitCorner(Point p, Rect c)
    {
        bool Near(double px, double py) =>
            (p.X - px) * (p.X - px) + (p.Y - py) * (p.Y - py) <= CornerHitRadius * CornerHitRadius;
        if (Near(c.Left, c.Top)) return DragMode.Tl;
        if (Near(c.Right, c.Top)) return DragMode.Tr;
        if (Near(c.Left, c.Bottom)) return DragMode.Bl;
        if (Near(c.Right, c.Bottom)) return DragMode.Br;
        return DragMode.None;
    }

    private void NotifyChanged() => CropChanged?.Invoke(_cropNorm);

    // ---------------------------------------------------------------- 比例约束

    /// <summary>
    /// 把当前选框调整为指定像素宽高比：取图片内该比例能放下的最大选框，
    /// 保持当前选框中心，靠边时自动平移回图片内。
    /// </summary>
    private void FitSelectionToAspect(double pixelRatio)
    {
        if (!HasImage || pixelRatio <= 0) return;

        // 归一化坐标下的宽高比：wn * imageW / (hn * imageH) = pixelRatio
        double normRatio = pixelRatio * _imageRect.Height / _imageRect.Width;
        if (double.IsNaN(normRatio) || double.IsInfinity(normRatio) || normRatio <= 0) return;

        double w = normRatio >= 1 ? 1 : normRatio;
        double h = normRatio >= 1 ? 1 / normRatio : 1;

        double cx = _cropNorm.X + _cropNorm.Width / 2;
        double cy = _cropNorm.Y + _cropNorm.Height / 2;
        double left = Math.Clamp(cx - w / 2, 0, Math.Max(0, 1 - w));
        double top = Math.Clamp(cy - h / 2, 0, Math.Max(0, 1 - h));
        _cropNorm = new Rect(left, top, w, h);
    }

    // ---------------------------------------------------------------- 坐标换算

    private Rect PixelRect() => new(
        _imageRect.X + _cropNorm.X * _imageRect.Width,
        _imageRect.Y + _cropNorm.Y * _imageRect.Height,
        _cropNorm.Width * _imageRect.Width,
        _cropNorm.Height * _imageRect.Height);

    private double NormX(double x) => Math.Clamp((x - _imageRect.X) / _imageRect.Width, 0, 1);

    private double NormY(double y) => Math.Clamp((y - _imageRect.Y) / _imageRect.Height, 0, 1);

    private static Rect FromEdges(double left, double top, double right, double bottom) =>
        new(left, top, right - left, bottom - top);
}
