using Microsoft.UI.Composition;
using Microsoft.UI.Composition.SystemBackdrops;
using Microsoft.UI.Xaml;
using Microsoft.UI.Xaml.Media;
using Windows.UI;

namespace ImageResize.Controls;

/// <summary>
/// 自定义系统背景：优先使用 DesktopAcrylic（Thin → Base）对窗口背后的内容做实时模糊，
/// 不支持或挂载失败时回退 Mica（BaseAlt → Base）；全部失败时由调用方提供纯色兜底。
/// 染色随浅色/深色/高对比度切换，浅色下高亮度、低染色，呈现透亮玻璃感。
/// </summary>
public sealed class FluentBackdrop : SystemBackdrop
{
    private DesktopAcrylicController? _acrylic;
    private MicaController? _mica;
    private SystemBackdropConfiguration? _config;
    private ICompositionSupportsSystemBackdrop? _target;

    private bool _dark = true;
    private bool _active = true;
    private bool _highContrast;
    private Color _highContrastColor = Color.FromArgb(255, 0, 0, 0);

    /// <summary>实际挂载状态变化时触发（挂载成功或失败回退），供宿主刷新纯色兜底。</summary>
    public event Action? AttachStateChanged;

    /// <summary>是否有背景控制器成功挂载（否则宿主应提供纯色兜底）。</summary>
    public bool IsAttached => _acrylic != null || _mica != null;

    public void SetTheme(bool dark, bool highContrast, Color highContrastColor)
    {
        _dark = dark;
        _highContrast = highContrast;
        _highContrastColor = highContrastColor;
        ApplyConfiguration();
        ApplyTint();
    }

    public void SetActive(bool active)
    {
        _active = active;
        if (_config != null) _config.IsInputActive = active;
    }

    protected override void OnTargetConnected(ICompositionSupportsSystemBackdrop connectedTarget, XamlRoot xamlRoot)
    {
        base.OnTargetConnected(connectedTarget, xamlRoot);
        Detach(notify: false);

        _target = connectedTarget;
        _config = new SystemBackdropConfiguration
        {
            IsInputActive = _active,
            Theme = _dark ? SystemBackdropTheme.Dark : SystemBackdropTheme.Light,
            IsHighContrast = _highContrast,
        };
        if (_highContrast) _config.HighContrastBackgroundColor = _highContrastColor;

        if (DesktopAcrylicController.IsSupported())
        {
            if (TryAttachAcrylic(DesktopAcrylicKind.Thin)) { }
            else TryAttachAcrylic(DesktopAcrylicKind.Base);
        }
        if (!IsAttached && MicaController.IsSupported())
        {
            if (TryAttachMica(MicaKind.BaseAlt)) { }
            else TryAttachMica(MicaKind.Base);
        }

        AttachStateChanged?.Invoke();
    }

    protected override void OnTargetDisconnected(ICompositionSupportsSystemBackdrop disconnectedTarget)
    {
        base.OnTargetDisconnected(disconnectedTarget);
        if (!ReferenceEquals(disconnectedTarget, _target)) return;
        Detach(disconnectedTarget, notify: true);
    }

    private bool TryAttachAcrylic(DesktopAcrylicKind kind)
    {
        if (_target == null || _config == null) return false;
        DesktopAcrylicController? controller = null;
        try
        {
            controller = new DesktopAcrylicController { Kind = kind };
            ApplyAcrylicTint(controller);
            controller.AddSystemBackdropTarget(_target);
            controller.SetSystemBackdropConfiguration(_config);
            _acrylic = controller;
            return true;
        }
        catch
        {
            if (controller != null)
            {
                try { controller.RemoveSystemBackdropTarget(_target); } catch { }
                controller.Dispose();
            }
            return false;
        }
    }

    private bool TryAttachMica(MicaKind kind)
    {
        if (_target == null || _config == null) return false;
        MicaController? controller = null;
        try
        {
            controller = new MicaController { Kind = kind };
            ApplyMicaTint(controller);
            controller.AddSystemBackdropTarget(_target);
            controller.SetSystemBackdropConfiguration(_config);
            _mica = controller;
            return true;
        }
        catch
        {
            if (controller != null)
            {
                try { controller.RemoveSystemBackdropTarget(_target); } catch { }
                controller.Dispose();
            }
            return false;
        }
    }

    private void Detach(ICompositionSupportsSystemBackdrop? target = null, bool notify = true)
    {
        bool hadController = IsAttached;
        var removeTarget = target ?? _target;

        if (_acrylic != null)
        {
            if (removeTarget != null) _acrylic.RemoveSystemBackdropTarget(removeTarget);
            _acrylic.Dispose();
            _acrylic = null;
        }
        if (_mica != null)
        {
            if (removeTarget != null) _mica.RemoveSystemBackdropTarget(removeTarget);
            _mica.Dispose();
            _mica = null;
        }
        _config = null;
        _target = null;

        if (notify && hadController) AttachStateChanged?.Invoke();
    }

    private void ApplyConfiguration()
    {
        if (_config == null) return;
        _config.IsInputActive = _active;
        _config.Theme = _dark ? SystemBackdropTheme.Dark : SystemBackdropTheme.Light;
        _config.IsHighContrast = _highContrast;
        if (_highContrast) _config.HighContrastBackgroundColor = _highContrastColor;
    }

    private void ApplyTint()
    {
        if (_acrylic != null) ApplyAcrylicTint(_acrylic);
        if (_mica != null) ApplyMicaTint(_mica);
    }

    private void ApplyAcrylicTint(DesktopAcrylicController controller)
    {
        if (_dark)
        {
            controller.TintColor = Color.FromArgb(255, 0x13, 0x1B, 0x27);
            controller.TintOpacity = 0.26f;
            controller.LuminosityOpacity = 0.45f;
            controller.FallbackColor = Color.FromArgb(255, 0x0E, 0x14, 0x1D);
        }
        else
        {
            controller.TintColor = Color.FromArgb(255, 0xFF, 0xFF, 0xFF);
            controller.TintOpacity = 0.14f;
            controller.LuminosityOpacity = 0.40f;
            controller.FallbackColor = Color.FromArgb(255, 0xF4, 0xF9, 0xFF);
        }
    }

    private void ApplyMicaTint(MicaController controller)
    {
        if (_dark)
        {
            controller.TintColor = Color.FromArgb(255, 0x13, 0x1B, 0x27);
            controller.TintOpacity = 0.45f;
            controller.LuminosityOpacity = 0.55f;
            controller.FallbackColor = Color.FromArgb(255, 0x0E, 0x14, 0x1D);
        }
        else
        {
            controller.TintColor = Color.FromArgb(255, 0xFF, 0xFF, 0xFF);
            controller.TintOpacity = 0.35f;
            controller.LuminosityOpacity = 0.85f;
            controller.FallbackColor = Color.FromArgb(255, 0xF6, 0xFA, 0xFF);
        }
    }
}
