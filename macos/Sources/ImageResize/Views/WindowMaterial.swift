import AppKit
import SwiftUI

extension View {
    @ViewBuilder
    func withWindowMaterial() -> some View {
        #if compiler(>=6.2)
        if #available(macOS 26, *) {
            // 由窗口容器承载全窗 Liquid Glass 背景，和标题栏共用同一层，
            // 玻璃层向窗口后方取样桌面。透明窗口配置探针叠在玻璃层里，
            // 保证窗口非不透明、材质铺满标题栏与内容区。
            containerBackground(for: .window) {
                ZStack {
                    Color.clear.glassEffect(.regular, in: .rect(cornerRadius: 0))
                    WindowConfiguratorView()
                        .frame(width: 1, height: 1)
                        .allowsHitTesting(false)
                }
            }
        } else {
            background { WindowMaterialBackground().ignoresSafeArea() }
        }
        #else
        background { WindowMaterialBackground().ignoresSafeArea() }
        #endif
    }
}

/// 取样窗口后方的内容，让桌面透过全窗材质模糊显示。
/// 由 SwiftUI 托管 AppKit 材质，确保模糊层位于画布下方。
private struct WindowMaterialBackground: NSViewRepresentable {
    var material: NSVisualEffectView.Material = .underWindowBackground

    func makeNSView(context: Context) -> NSVisualEffectView {
        let effect = MaterialView()
        effect.material = material
        effect.blendingMode = .behindWindow
        effect.state = .followsWindowActiveState
        return effect
    }

    func updateNSView(_ view: NSVisualEffectView, context: Context) {}

    /// 在挂上窗口时配置透明与 `fullSizeContentView`，让材质铺满标题栏与内容区。
    private final class MaterialView: NSVisualEffectView {
        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            if let window { configureWindow(window) }
        }
    }
}

/// 无绘制探针：只借 Liquid Glass 背景层挂上窗口的机会配置窗口。
private struct WindowConfiguratorView: NSViewRepresentable {
    func makeNSView(context: Context) -> NSView { ConfiguratorView() }
    func updateNSView(_ view: NSView, context: Context) {}

    private final class ConfiguratorView: NSView {
        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            if let window { configureWindow(window) }
        }
    }
}

/// 窗口必须非不透明，behindWindow 材质与 Liquid Glass 才能透出桌面。
private func configureWindow(_ window: NSWindow) {
    window.isOpaque = false
    window.backgroundColor = .clear
    window.titlebarAppearsTransparent = true
    window.titleVisibility = .hidden
    window.titlebarSeparatorStyle = .none
    window.styleMask.insert(.fullSizeContentView)
}
