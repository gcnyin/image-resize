import SwiftUI

@main
struct ImageResizeApp: App {
    var body: some Scene {
        WindowGroup("图片工具") {
            MainWindowView()
                .frame(minWidth: 740, minHeight: 530)
        }
        .defaultSize(width: 1080, height: 700)
        .windowResizability(.contentMinSize)
        .windowToolbarStyle(.unified)
        .commands { EditorCommands() }
    }
}

struct EditorCommands: Commands {
    @FocusedObject private var editor: Editor?

    var body: some Commands {
        CommandGroup(after: .newItem) {
            Button("打开图片…") { editor?.open() }
                .keyboardShortcut("o")
                .disabled(editor?.busy != false)
        }
        CommandGroup(replacing: .saveItem) {
            Button("导出图片…") { editor?.export() }
                .keyboardShortcut("s")
                .disabled(editor?.ready != true)
        }
        CommandGroup(replacing: .undoRedo) {
            Button("撤销") { editor?.undo() }
                .keyboardShortcut("z")
                .disabled(editor?.canUndo != true)
            Button("重做") { editor?.redo() }
                .keyboardShortcut("z", modifiers: [.command, .shift])
                .disabled(editor?.canRedo != true)
        }
        CommandMenu("图像") {
            Button("向左旋转 90°") { editor?.rotate(clockwise: false) }
                .keyboardShortcut("l")
                .disabled(editor?.ready != true)
            Button("向右旋转 90°") { editor?.rotate(clockwise: true) }
                .keyboardShortcut("r")
                .disabled(editor?.ready != true)
            Divider()
            Button("应用编辑") { editor?.apply() }
                .keyboardShortcut(.return, modifiers: .command)
                .disabled(editor?.canApply != true || editor?.inspectorVisible != true)
        }
    }
}
