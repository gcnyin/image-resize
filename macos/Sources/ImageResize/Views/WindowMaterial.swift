import AppKit
import SwiftUI

extension View {
    /// 由窗口容器承载全窗 Liquid Glass 背景，和标题栏共用同一层，
    /// 玻璃层向窗口后方取样桌面。透明窗口配置探针叠在玻璃层里，
    /// 保证窗口非不透明、材质铺满标题栏与内容区。
    func withWindowMaterial() -> some View {
        containerBackground(for: .window) {
            ZStack {
                Color.clear.glassEffect(.regular, in: .rect(cornerRadius: 0))
                WindowConfiguratorView()
                    .frame(width: 1, height: 1)
                    .allowsHitTesting(false)
            }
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

/// 窗口必须非不透明，Liquid Glass 才能透出桌面。
private func configureWindow(_ window: NSWindow) {
    window.isOpaque = false
    window.backgroundColor = .clear
    window.titlebarAppearsTransparent = true
    window.titleVisibility = .hidden
    window.titlebarSeparatorStyle = .none
    window.styleMask.insert(.fullSizeContentView)
}
