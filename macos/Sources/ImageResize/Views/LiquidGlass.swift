import SwiftUI

enum LiquidGlass {
    static var isAvailable: Bool {
        // Xcode 26 起提供 Liquid Glass，旧版 Xcode 仍能构建兼容界面。
        #if compiler(>=6.2)
        if #available(macOS 26, *) { return true }
        #endif
        return false
    }
}

extension View {
    @ViewBuilder
    func liquidGlassSurface(cornerRadius: CGFloat) -> some View {
        #if compiler(>=6.2)
        if #available(macOS 26, *) {
            glassEffect(.regular, in: .rect(cornerRadius: cornerRadius))
        } else {
            self
        }
        #else
        self
        #endif
    }
}
