import AppKit
import SwiftUI

/// 把 SwiftUI 窗口交给模型设置标题、代表文件和未导出状态，并安装关闭保护。
struct WindowAccessor: NSViewRepresentable {
    let model: EditorModel

    func makeNSView(context: Context) -> WindowHookView {
        let view = WindowHookView()
        view.onWindow = { [weak model] window in
            model?.attach(window: window)
        }
        return view
    }

    func updateNSView(_ view: WindowHookView, context: Context) {
        view.onWindow = { [weak model] window in
            model?.attach(window: window)
        }
        if let window = view.window {
            model.attach(window: window)
        }
    }
}

@MainActor
final class WindowHookView: NSView {
    var onWindow: ((NSWindow) -> Void)?
    private weak var observedWindow: NSWindow?

    override func viewDidMoveToWindow() {
        super.viewDidMoveToWindow()
        if let window {
            onWindow?(window)
            if observedWindow !== window {
                if let observedWindow {
                    NotificationCenter.default.removeObserver(
                        self,
                        name: NSWindow.didChangeBackingPropertiesNotification,
                        object: observedWindow
                    )
                }
                observedWindow = window
                NotificationCenter.default.addObserver(
                    self,
                    selector: #selector(backingPropertiesDidChange),
                    name: NSWindow.didChangeBackingPropertiesNotification,
                    object: window
                )
            }
        }
    }

    @objc private func backingPropertiesDidChange() {
        if let window {
            onWindow?(window)
        }
    }
}

/// NSWindowDelegate 是 Objective-C 协议。这里拦截 windowShouldClose，其余回调
/// 原样转给 SwiftUI 原来的 delegate，避免破坏场景自己的窗口生命周期处理。
@MainActor
final class WindowCloseDelegate: NSObject, NSWindowDelegate {
    private weak var model: EditorModel?
    private weak var window: NSWindow?
    private var originalDelegate: NSWindowDelegate?

    init(model: EditorModel, window: NSWindow) {
        self.model = model
        self.window = window
        super.init()
    }

    func install() {
        guard let window, window.delegate !== self else { return }
        originalDelegate = window.delegate
        window.delegate = self
    }

    func windowShouldClose(_ sender: NSWindow) -> Bool {
        guard let model else {
            return originalDelegate?.windowShouldClose?(sender) ?? true
        }
        guard model.windowShouldClose(sender) else { return false }
        return originalDelegate?.windowShouldClose?(sender) ?? true
    }

    func windowWillClose(_ notification: Notification) {
        model?.windowDidClose()
        originalDelegate?.windowWillClose?(notification)
    }

    override func responds(to aSelector: Selector!) -> Bool {
        super.responds(to: aSelector) || originalDelegate?.responds(to: aSelector) == true
    }

    override func forwardingTarget(for aSelector: Selector!) -> Any? {
        if originalDelegate?.responds(to: aSelector) == true {
            return originalDelegate
        }
        return super.forwardingTarget(for: aSelector)
    }
}
