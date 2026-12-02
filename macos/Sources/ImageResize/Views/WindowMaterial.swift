import AppKit
import SwiftUI

/// 全窗背景材质：对应 Windows 版的 Mica —— 桌面在窗口后方模糊透出，图片直接铺在材质上，
/// 不再有画布自己的纯色底。
///
/// 关键点：`NSVisualEffectView` 必须由 SwiftUI 托管（不可手动插入到 `window.contentView` /
/// `AppKitWindowHostingView` 中，否则外部 subview 的 backing layer 会被排在 SwiftUI 的
/// `CALayer` 之上并遮挡全部界面）。配合 `.safeAreaInset` 之后的 `.ignoresSafeArea()`，
/// 标题栏与内容区共用同一块全窗材质，没有分隔线或色带。
struct WindowMaterialBackground: NSViewRepresentable {
    func makeNSView(context: Context) -> NSVisualEffectView {
        let effect = MaterialView()
        effect.material = .underWindowBackground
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
