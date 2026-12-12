import AppKit
import SwiftUI

extension View {
    @ViewBuilder
    func withWindowMaterial() -> some View {
        #if compiler(>=6.2)
        if #available(macOS 26, *) {
            // 由窗口容器承载模糊层，和标题栏使用同一个背景。
            containerBackground(for: .window) {
                WindowMaterialBackground(material: .sidebar)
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
            guard let window else { return }

            // 窗口必须非不透明，behindWindow 材质才能透出桌面。
            window.isOpaque = false
            window.backgroundColor = .clear
            window.titlebarAppearsTransparent = true
            window.titleVisibility = .hidden
            window.titlebarSeparatorStyle = .none
            window.styleMask.insert(.fullSizeContentView)
        }
    }
}
