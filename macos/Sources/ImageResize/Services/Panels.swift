import AppKit
import UniformTypeIdentifiers

/// 打开 / 导出对话框。都尽量作为当前窗口的 sheet 出现，而不是阻塞整个应用。
enum Panels {
    @MainActor
    static func pickOpenImage(in window: NSWindow?) async -> URL? {
        let panel = NSOpenPanel()
        panel.canChooseFiles = true
        panel.canChooseDirectories = false
        panel.allowsMultipleSelection = false
        panel.allowedContentTypes = [.image]
        panel.message = "选择一张图片"
        panel.prompt = "打开"
        guard await run(panel, in: window) == .OK else { return nil }
        return panel.url
    }

    /// 导出对话框：按原格式锁定单一扩展名，默认写到源文件所在目录。
    /// - Returns: 目标 URL；用户取消返回 nil。
    @MainActor
    static func pickExportURL(
        in window: NSWindow?,
        sourceURL: URL?,
        ext: String,
        label: String
    ) async -> URL? {
        let panel = NSSavePanel()
        panel.nameFieldStringValue = defaultExportName(sourcePath: sourceURL?.path)
        if let directory = sourceURL?.deletingLastPathComponent() {
            panel.directoryURL = directory
        }
        if let utType = UTType(filenameExtension: ext) {
            panel.allowedContentTypes = [utType]
        }
        panel.message = "导出为 \(label)"
        panel.prompt = "导出"
        guard await run(panel, in: window) == .OK else { return nil }
        return panel.url
    }

    static func defaultExportName(sourcePath: String?) -> String {
        let stem = sourcePath.map {
            URL(fileURLWithPath: $0).deletingPathExtension().lastPathComponent
        } ?? "image"
        return "\(stem)-edit"
    }

    @MainActor
    private static func run(
        _ panel: NSSavePanel,
        in window: NSWindow?
    ) async -> NSApplication.ModalResponse {
        guard let window else { return panel.runModal() }
        return await withCheckedContinuation { continuation in
            panel.beginSheetModal(for: window) { response in
                continuation.resume(returning: response)
            }
        }
    }
}
