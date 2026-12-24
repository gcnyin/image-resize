import AppKit
import SwiftUI

@main
struct ImageResizeApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @StateObject private var model: EditorModel

    /// 支持命令行直接打开图片：`ImageResize 图片路径`
    private let initialPath: String?

    init() {
        let args = ProcessInfo.processInfo.arguments
        initialPath = args.count > 1 && FileManager.default.fileExists(atPath: args[1]) ? args[1] : nil
        _model = StateObject(wrappedValue: EditorModel())
    }

    var body: some Scene {
        Window("图片工具", id: "editor") {
            MainWindowView(model: model, initialPath: initialPath)
                .onAppear {
                    appDelegate.model = model
                }
        }
        .defaultSize(width: 1100, height: 760)
        .windowResizability(.contentMinSize)
        .windowToolbarStyle(.unified)
        .commands {
            EditorCommands(model: model)
        }
    }
}

@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate {
    weak var model: EditorModel?

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool {
        true
    }

    func applicationShouldTerminate(
        _ sender: NSApplication
    ) -> NSApplication.TerminateReply {
        guard let model, model.needsTerminationConfirmation else {
            return .terminateNow
        }
        model.beginTermination { proceed in
            sender.reply(toApplicationShouldTerminate: proceed)
        }
        return .terminateLater
    }
}

struct EditorCommands: Commands {
    @ObservedObject var model: EditorModel

    var body: some Commands {
        CommandGroup(replacing: .newItem) {
            Button("打开…") {
                model.requestOpenImage()
            }
            .keyboardShortcut("o", modifiers: .command)
            .disabled(!model.canOpen)
        }

        CommandGroup(replacing: .saveItem) {
            Button("导出…") {
                model.requestExport()
            }
            .keyboardShortcut("e", modifiers: [.command, .shift])
            .disabled(!model.canExport)
        }

        CommandGroup(replacing: .undoRedo) {
            Button(model.undoActionName ?? "撤销") {
                model.undo()
            }
            .keyboardShortcut("z", modifiers: .command)
            .disabled(!model.canUndo)

            Button(model.redoActionName ?? "重做") {
                model.redo()
            }
            .keyboardShortcut("z", modifiers: [.command, .shift])
            .disabled(!model.canRedo)
        }

        CommandMenu("显示") {
            Button("实际大小") {
                model.zoomToActualSize()
            }
            .keyboardShortcut("0", modifiers: .command)
            .disabled(!model.hasImage)

            Button("适合窗口") {
                model.zoomToFit()
            }
            .keyboardShortcut("9", modifiers: .command)
            .disabled(!model.hasImage)

            Divider()

            Button("放大") {
                model.zoomIn()
            }
            .keyboardShortcut("+", modifiers: .command)
            .disabled(!model.hasImage)

            Button("缩小") {
                model.zoomOut()
            }
            .keyboardShortcut("-", modifiers: .command)
            .disabled(!model.hasImage)

            Divider()

            Button(model.showInspector ? "隐藏检查器" : "显示检查器") {
                model.toggleInspector()
            }
            .keyboardShortcut("i", modifiers: [.command, .option])
        }
    }
}
