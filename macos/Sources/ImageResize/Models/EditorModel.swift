import AppKit
import SwiftUI
import UniformTypeIdentifiers

enum EditMode: String, CaseIterable, Identifiable {
    case crop, resize, rotate

    var id: String { rawValue }

    var title: String {
        switch self {
        case .crop: return "裁剪"
        case .resize: return "缩放"
        case .rotate: return "旋转"
        }
    }
}

enum ViewZoom: Equatable {
    case fit
    case percent(Double)
}

enum NoticeSeverity {
    case info, success, error

    var systemImage: String {
        switch self {
        case .info: return "info.circle.fill"
        case .success: return "checkmark.circle.fill"
        case .error: return "exclamationmark.triangle.fill"
        }
    }

    var color: Color {
        switch self {
        case .info: return .accentColor
        case .success: return .green
        case .error: return .red
        }
    }
}

struct Notice: Identifiable, Equatable {
    let id = UUID()
    let severity: NoticeSeverity
    let message: String
    let revealURL: URL?

    init(severity: NoticeSeverity, message: String, revealURL: URL? = nil) {
        self.severity = severity
        self.message = message
        self.revealURL = revealURL
    }
}

struct EditorAlert: Identifiable {
    enum Retry {
        case load(URL)
        case export
    }

    let id = UUID()
    let title: String
    let message: String
    let retry: Retry?
}

struct CropPixelRect: Equatable {
    var x: Int
    var y: Int
    var width: Int
    var height: Int
}

/// 主窗口唯一的编辑状态。窗口、菜单命令和各个子视图都读写这一个模型。
@MainActor
final class EditorModel: ObservableObject {
    private static let fullRect = CGRect(x: 0, y: 0, width: 1, height: 1)

    @Published private(set) var current: CGImage?
    @Published private(set) var source: LoadedImage?
    @Published private(set) var sourceURL: URL?
    @Published private(set) var mode: EditMode = .crop
    @Published private(set) var percent = 50
    @Published private(set) var cropRatio: CropAspectRatio = .free
    @Published var cropNorm = EditorModel.fullRect
    @Published private(set) var history = EditHistory()
    @Published private(set) var busy = false
    @Published private(set) var operationLabel: String?
    @Published private(set) var notice: Notice?
    @Published var alert: EditorAlert?
    @Published var showInspector = true
    @Published private(set) var viewZoom: ViewZoom = .fit
    @Published private(set) var viewportSize = CGSize.zero
    @Published private(set) var backingScale: CGFloat = 2

    private var didStart = false
    weak var window: NSWindow?
    var closeDelegate: WindowCloseDelegate?
    private var isResolvingUnsavedChanges = false
    private var allowNextWindowClose = false
    private var pendingTerminationReply: ((Bool) -> Void)?

    // MARK: - 状态派生

    var hasImage: Bool { current != nil }
    var canOpen: Bool { !busy }
    var canExport: Bool { current != nil && !busy }
    var canUndo: Bool { history.canUndo && !busy }
    var canRedo: Bool { history.canRedo && !busy }
    var undoActionName: String? { history.undoTitle.map { "撤销\($0)" } }
    var redoActionName: String? { history.redoTitle.map { "重做\($0)" } }
    var hasUnexportedChanges: Bool { current != nil && history.isDirty }
    var needsTerminationConfirmation: Bool {
        busy || hasUnexportedChanges || isResolvingUnsavedChanges
    }

    var windowTitle: String {
        guard current != nil else { return "未选择图片" }
        return sourceURL?.lastPathComponent ?? "未命名"
    }

    var normalizedCropAspect: CGFloat? {
        guard let current else { return nil }
        return cropRatio.normalizedAspect(imageWidth: current.width, imageHeight: current.height)
    }

    var cropPixelRect: CropPixelRect {
        guard let current else { return CropPixelRect(x: 0, y: 0, width: 0, height: 0) }
        let width = clamp(Int((cropNorm.width * CGFloat(current.width)).rounded()), 1, current.width)
        let height = clamp(Int((cropNorm.height * CGFloat(current.height)).rounded()), 1, current.height)
        let x = clamp(Int((cropNorm.minX * CGFloat(current.width)).rounded()), 0, current.width - width)
        let y = clamp(Int((cropNorm.minY * CGFloat(current.height)).rounded()), 0, current.height - height)
        return CropPixelRect(x: x, y: y, width: width, height: height)
    }

    var targetPixelSize: (width: Int, height: Int)? {
        guard let current else { return nil }
        return (
            ImageMath.targetSize(current.width, percent),
            ImageMath.targetSize(current.height, percent)
        )
    }

    var infoText: String {
        guard let current, let source else { return "尚未打开图片" }
        let label = Self.formatLabel(source)
        switch mode {
        case .crop:
            let pixels = cropPixelRect
            return "当前 \(current.width)×\(current.height) · 选区 \(pixels.width)×\(pixels.height) · 原图 \(source.sourceWidth)×\(source.sourceHeight) \(label)"
        case .resize:
            let target = targetPixelSize ?? (current.width, current.height)
            return "输出 \(target.width)×\(target.height) · 当前 \(current.width)×\(current.height) · 原图 \(source.sourceWidth)×\(source.sourceHeight) \(label)"
        case .rotate:
            return "当前 \(current.width)×\(current.height) · 旋转 90° 会交换宽高 · 原图 \(source.sourceWidth)×\(source.sourceHeight) \(label)"
        }
    }

    var formatForExport: (label: String, ext: String) {
        guard let source else { return ("JPEG 图片", "jpg") }
        switch source.format {
        case .png: return ("PNG 图片", "png")
        case .webp: return ("WebP 图片", "webp")
        case .heif: return ("HEIC 图片", "heic")
        case .jpeg, .unknown: return ("JPEG 图片", "jpg")
        }
    }

    var actualSizeScale: CGFloat { 1 / max(1, backingScale) }

    // MARK: - 生命周期和窗口

    func start(with initialPath: String?) {
        guard !didStart else { return }
        didStart = true
        guard let initialPath, FileManager.default.fileExists(atPath: initialPath) else { return }
        Task {
            await replaceImage(with: URL(fileURLWithPath: initialPath))
        }
    }

    func attach(window: NSWindow) {
        if self.window !== window {
            self.window = window
            let delegate = WindowCloseDelegate(model: self, window: window)
            closeDelegate = delegate
            delegate.install()
            window.titleVisibility = .visible
        } else if window.delegate !== closeDelegate {
            closeDelegate?.install()
        }
        syncWindowChrome()
        refreshBackingScale()
    }

    func refreshBackingScale() {
        let scale = window?.backingScaleFactor ?? 2
        if abs(scale - backingScale) > 0.01 {
            backingScale = scale
        }
    }

    func syncWindowChrome() {
        guard let window else { return }
        window.title = windowTitle
        window.representedURL = hasImage ? sourceURL : nil
        window.isDocumentEdited = hasUnexportedChanges
        window.subtitle = hasUnexportedChanges ? "已编辑" : ""
    }

    func windowDidClose() {
        window = nil
        closeDelegate = nil
        current = nil
        source = nil
        sourceURL = nil
        mode = .crop
        percent = 50
        cropRatio = .free
        cropNorm = Self.fullRect
        history = EditHistory()
        busy = false
        operationLabel = nil
        notice = nil
        alert = nil
        viewZoom = .fit
        allowNextWindowClose = false
    }

    // MARK: - 打开和导出

    func requestOpenImage() {
        guard canOpen else { return }
        Task {
            guard let url = await Panels.pickOpenImage(in: window) else { return }
            await replaceImage(with: url)
        }
    }

    func handleOpenURL(_ url: URL) {
        guard url.isFileURL, !busy else { return }
        Task {
            await replaceImage(with: url)
        }
    }

    func handleDrop(_ urls: [URL]) -> Bool {
        guard !busy else {
            setNotice("正在处理图片，请稍候再拖入。", severity: .info)
            return false
        }
        let valid = urls.filter(Self.isSupportedImage)
        guard valid.count == 1, let url = valid.first else {
            setNotice(
                valid.isEmpty ? "请拖入图片文件。" : "一次只能打开一张图片。",
                severity: .info
            )
            return false
        }
        handleOpenURL(url)
        return true
    }

    func requestExport() {
        guard canExport else { return }
        Task {
            _ = await exportCurrentImage()
        }
    }

    /// 当前版本总是导出副本，原文件保持不变，因此“是否已导出”是未导出修改的基线。
    func exportCurrentImage() async -> Bool {
        guard let image = current, let source, !busy else { return false }
        let format = formatForExport
        guard let url = await Panels.pickExportURL(
            in: window,
            sourceURL: sourceURL,
            ext: format.ext,
            label: format.label
        ) else { return false }

        busy = true
        operationLabel = "正在导出…"
        notice = nil
        do {
            let encoded = try await Task.detached(priority: .userInitiated) {
                try ImageEncoder.encode(
                    image,
                    sourceKind: source.format,
                    sourceFileBytes: source.sourceFileBytes,
                    sourcePixels: Int64(source.sourceWidth) * Int64(source.sourceHeight),
                    sourceWebpLossless: source.webpLossless
                )
            }.value
            try await Task.detached(priority: .utility) {
                try encoded.data.write(to: url, options: .atomic)
            }.value

            var updatedHistory = history
            updatedHistory.markExported()
            history = updatedHistory
            let kb = (encoded.data.count + 1023) / 1024
            let message = "已导出 \(url.lastPathComponent)（\(kb) KB）"
            notice = Notice(severity: .success, message: message, revealURL: url)
            announce(message)
            syncWindowChrome()
            finishBusy()
            return true
        } catch {
            finishBusy()
            presentError(
                title: "无法导出图片",
                message: error.localizedDescription,
                retry: .export
            )
            return false
        }
    }

    func revealInFinder(_ url: URL) {
        NSWorkspace.shared.activateFileViewerSelecting([url])
    }

    func retry(_ action: EditorAlert.Retry) {
        switch action {
        case .load(let url):
            Task { await replaceImage(with: url) }
        case .export:
            requestExport()
        }
    }

    private func replaceImage(with url: URL) async {
        guard !busy else { return }
        if hasUnexportedChanges {
            guard await resolveUnsavedChanges() else { return }
        }
        await loadImage(from: url)
    }

    private func loadImage(from url: URL) async {
        guard !busy else { return }
        busy = true
        operationLabel = "正在载入图片…"
        notice = nil
        do {
            let path = url.path
            let loaded = try await Task.detached(priority: .userInitiated) {
                try ImageLoader.load(path: path)
            }.value
            install(loaded, from: url)
            let message = "已打开 \(url.lastPathComponent)"
            notice = Notice(severity: .success, message: message)
            announce("\(message)，\(loaded.sourceWidth)×\(loaded.sourceHeight)")
        } catch {
            presentError(
                title: "无法打开图片",
                message: error.localizedDescription,
                retry: .load(url)
            )
        }
        finishBusy()
        syncWindowChrome()
    }

    private func install(_ image: LoadedImage, from url: URL) {
        current = image.cgImage
        source = image
        sourceURL = url
        mode = .crop
        percent = 50
        cropRatio = .free
        cropNorm = Self.fullRect
        history = EditHistory()
        viewZoom = .fit
        alert = nil
    }

    // MARK: - 裁剪、缩放和旋转

    func selectMode(_ newMode: EditMode) {
        guard mode != newMode else { return }
        mode = newMode
        notice = nil
    }

    func selectCropRatio(_ ratio: CropAspectRatio) {
        guard let current, !busy else { return }
        cropRatio = ratio
        cropNorm = ratio.centeredNorm(imageWidth: current.width, imageHeight: current.height)
        notice = nil
    }

    func resetCropSelection() {
        guard let current, !busy else { return }
        cropNorm = cropRatio.centeredNorm(imageWidth: current.width, imageHeight: current.height)
        notice = nil
    }

    func setCropPixelRect(_ rect: CropPixelRect) {
        guard let current, !busy else { return }
        let width = clamp(rect.width, 1, current.width)
        let height = clamp(rect.height, 1, current.height)
        let x = clamp(rect.x, 0, current.width - width)
        let y = clamp(rect.y, 0, current.height - height)
        cropNorm = CGRect(
            x: CGFloat(x) / CGFloat(current.width),
            y: CGFloat(y) / CGFloat(current.height),
            width: CGFloat(width) / CGFloat(current.width),
            height: CGFloat(height) / CGFloat(current.height)
        )
    }

    func setCropX(_ value: Int) {
        guard let current else { return }
        var pixels = cropPixelRect
        pixels.x = clamp(value, 0, current.width - pixels.width)
        setCropPixelRect(pixels)
    }

    func setCropY(_ value: Int) {
        guard let current else { return }
        var pixels = cropPixelRect
        pixels.y = clamp(value, 0, current.height - pixels.height)
        setCropPixelRect(pixels)
    }

    /// 锁定比例时按比例单位取整，宽度决定高度；自由比例只改宽度。
    func setCropWidth(_ value: Int) {
        guard let current, !busy else { return }
        var pixels = cropPixelRect
        let desired = clamp(value, 1, current.width)
        if let ratio = ratioUnit(for: current) {
            let maxUnits = min(current.width / ratio.width, current.height / ratio.height)
            let units = clamp(desired / ratio.width, 1, maxUnits)
            pixels.width = units * ratio.width
            pixels.height = units * ratio.height
        } else {
            pixels.width = desired
        }
        pixels.x = clamp(pixels.x, 0, current.width - pixels.width)
        pixels.y = clamp(pixels.y, 0, current.height - pixels.height)
        setCropPixelRect(pixels)
    }

    /// 锁定比例时高度决定宽度。
    func setCropHeight(_ value: Int) {
        guard let current, !busy else { return }
        var pixels = cropPixelRect
        let desired = clamp(value, 1, current.height)
        if let ratio = ratioUnit(for: current) {
            let maxUnits = min(current.width / ratio.width, current.height / ratio.height)
            let units = clamp(desired / ratio.height, 1, maxUnits)
            pixels.width = units * ratio.width
            pixels.height = units * ratio.height
        } else {
            pixels.height = desired
        }
        pixels.x = clamp(pixels.x, 0, current.width - pixels.width)
        pixels.y = clamp(pixels.y, 0, current.height - pixels.height)
        setCropPixelRect(pixels)
    }

    func applyCrop() {
        guard let current, !busy else { return }
        if cropNorm.width >= 0.999 && cropNorm.height >= 0.999 {
            setNotice("选框已覆盖全图，无需裁剪。", severity: .info)
            return
        }
        let operation = EditOperation.crop(rect: cropNorm, ratio: cropRatio)
        run(operation, on: current)
    }

    func setPercent(_ value: Int) {
        percent = clamp(value, 10, 100)
    }

    func applyResize() {
        guard let current, !busy else { return }
        if percent >= 100 {
            setNotice("比例已是 100%，无需缩放。", severity: .info)
            return
        }
        run(.resize(percent: percent), on: current)
    }

    func rotate(clockwise: Bool) {
        guard let current, !busy else { return }
        run(.rotate(clockwise: clockwise), on: current)
    }

    private func run(_ operation: EditOperation, on image: CGImage) {
        let before = CropSelection(rect: cropNorm, ratio: cropRatio)
        busy = true
        operationLabel = "正在\(operation.title)…"
        notice = nil
        Task {
            let output = await Task.detached(priority: .userInitiated) {
                operation.apply(to: image)
            }.value
            let after = operation.selection(after: before)
            current = output
            cropNorm = after.rect
            cropRatio = after.ratio
            var updatedHistory = history
            updatedHistory.record(
                EditRecord(
                    operation: operation,
                    selectionBefore: before,
                    selectionAfter: after
                )
            )
            history = updatedHistory
            let message = "已\(operation.title)：\(output.width)×\(output.height)"
            notice = Notice(severity: .success, message: message)
            announce(message)
            finishBusy()
            syncWindowChrome()
        }
    }

    // MARK: - 撤销和重做

    func undo() {
        guard !busy, current != nil, let original = source?.cgImage else { return }
        var updatedHistory = history
        guard let record = updatedHistory.undo() else { return }
        history = updatedHistory
        rebuild(
            from: original,
            operations: updatedHistory.operations,
            selection: record.selectionBefore,
            label: "正在撤销\(record.operation.title)…",
            completion: "已撤销\(record.operation.title)"
        )
    }

    func redo() {
        guard !busy, current != nil, let original = source?.cgImage else { return }
        var updatedHistory = history
        guard let record = updatedHistory.redo() else { return }
        history = updatedHistory
        rebuild(
            from: original,
            operations: updatedHistory.operations,
            selection: record.selectionAfter,
            label: "正在重做\(record.operation.title)…",
            completion: "已重做\(record.operation.title)"
        )
    }

    private func rebuild(
        from original: CGImage,
        operations: [EditOperation],
        selection: CropSelection,
        label: String,
        completion: String
    ) {
        busy = true
        operationLabel = label
        notice = nil
        Task {
            let output = await Task.detached(priority: .userInitiated) {
                operations.reduce(original) { image, operation in
                    operation.apply(to: image)
                }
            }.value
            current = output
            cropNorm = selection.rect
            cropRatio = selection.ratio
            let message = "\(completion)：\(output.width)×\(output.height)"
            notice = Notice(severity: .success, message: message)
            announce(message)
            finishBusy()
            syncWindowChrome()
        }
    }

    // MARK: - 视图缩放

    func updateViewport(_ size: CGSize) {
        guard size.width > 0, size.height > 0, size != viewportSize else { return }
        viewportSize = size
    }

    func fitScale(in viewport: CGSize) -> CGFloat {
        guard let current, viewport.width > 0, viewport.height > 0 else { return actualSizeScale }
        let availableW = max(1, viewport.width - 32)
        let availableH = max(1, viewport.height - 32)
        let fit = min(availableW / CGFloat(current.width), availableH / CGFloat(current.height))
        // 小图在“适合窗口”下也不超过实际大小，避免把它放大成马赛克。
        return min(fit, actualSizeScale)
    }

    func viewScale(in viewport: CGSize) -> CGFloat {
        switch viewZoom {
        case .fit:
            return fitScale(in: viewport)
        case .percent(let percent):
            return actualSizeScale * CGFloat(percent / 100)
        }
    }

    func displayedZoomPercent(in viewport: CGSize) -> Int {
        guard hasImage else { return 100 }
        let scale = viewScale(in: viewport)
        return max(1, Int((scale / actualSizeScale * 100).rounded()))
    }

    var zoomTitle: String {
        guard hasImage, viewportSize.width > 0 else { return "适合" }
        switch viewZoom {
        case .fit: return "适合 \(displayedZoomPercent(in: viewportSize))%"
        case .percent: return "\(displayedZoomPercent(in: viewportSize))%"
        }
    }

    func zoomToFit() {
        guard hasImage else { return }
        viewZoom = .fit
    }

    func zoomToActualSize() {
        guard hasImage else { return }
        viewZoom = .percent(100)
    }

    func zoomIn() {
        guard hasImage else { return }
        let current = displayedZoomPercent(in: viewportSize)
        let steps: [Double] = [25, 50, 75, 100, 125, 150, 200, 300, 400, 600, 800]
        if let next = steps.first(where: { $0 > Double(current) + 0.5 }) {
            viewZoom = .percent(next)
        } else {
            viewZoom = .percent(min(1600, Double(current) * 2))
        }
    }

    func zoomOut() {
        guard hasImage else { return }
        let current = displayedZoomPercent(in: viewportSize)
        let steps: [Double] = [25, 50, 75, 100, 125, 150, 200, 300, 400, 600, 800]
        if let previous = steps.last(where: { $0 < Double(current) - 0.5 }) {
            viewZoom = .percent(previous)
        } else {
            viewZoom = .percent(10)
        }
    }

    func toggleInspector() {
        showInspector.toggle()
    }

    // MARK: - 未导出修改确认

    func windowShouldClose(_ window: NSWindow) -> Bool {
        if allowNextWindowClose {
            allowNextWindowClose = false
            return true
        }
        if busy {
            setNotice("正在处理图片，请稍候再关闭窗口。", severity: .info)
            return false
        }
        guard hasUnexportedChanges else { return true }
        guard !isResolvingUnsavedChanges else { return false }
        Task {
            if await resolveUnsavedChanges() {
                allowNextWindowClose = true
                window.close()
            }
        }
        return false
    }

    func beginTermination(reply: @escaping (Bool) -> Void) {
        if busy {
            pendingTerminationReply = reply
            return
        }
        if isResolvingUnsavedChanges {
            reply(false)
            return
        }
        guard hasUnexportedChanges else {
            reply(true)
            return
        }
        Task {
            let proceed = await resolveUnsavedChanges()
            reply(proceed)
        }
    }

    /// 返回现在是否可以丢弃当前图/关闭/退出；选择导出但取消保存时返回 false。
    private func resolveUnsavedChanges() async -> Bool {
        guard hasUnexportedChanges else { return true }
        guard !isResolvingUnsavedChanges else { return false }
        isResolvingUnsavedChanges = true
        defer { isResolvingUnsavedChanges = false }

        switch await presentUnsavedChangesPrompt() {
        case .cancel:
            return false
        case .discard:
            return true
        case .export:
            return await exportCurrentImage()
        }
    }

    private enum UnsavedChoice {
        case export, discard, cancel
    }

    private func presentUnsavedChangesPrompt() async -> UnsavedChoice {
        let prompt = NSAlert()
        prompt.alertStyle = .warning
        prompt.messageText = "要导出对当前图片的更改吗？"
        prompt.informativeText = "如果不导出，这些更改将会丢失。原文件不会被修改。"
        prompt.addButton(withTitle: "导出…")
        prompt.addButton(withTitle: "不导出")
        let cancel = prompt.addButton(withTitle: "取消")
        cancel.keyEquivalent = "\u{1b}"

        let response: NSApplication.ModalResponse
        if let window {
            response = await withCheckedContinuation { continuation in
                prompt.beginSheetModal(for: window) { result in
                    continuation.resume(returning: result)
                }
            }
        } else {
            response = prompt.runModal()
        }
        switch response {
        case .alertFirstButtonReturn: return .export
        case .alertSecondButtonReturn: return .discard
        default: return .cancel
        }
    }

    // MARK: - 辅助

    private func finishBusy() {
        busy = false
        operationLabel = nil
        // 等本轮导出/确认流程退回主循环后再处理积压的退出请求，避免把“正在
        // 从关闭确认框里导出”误判为还在确认而导致退出被取消。
        if pendingTerminationReply != nil {
            DispatchQueue.main.async { [weak self] in
                guard let self, let reply = self.pendingTerminationReply else { return }
                self.pendingTerminationReply = nil
                self.beginTermination(reply: reply)
            }
        }
    }

    private func setNotice(_ message: String, severity: NoticeSeverity) {
        notice = Notice(severity: severity, message: message)
        announce(message)
    }

    private func presentError(title: String, message: String, retry: EditorAlert.Retry?) {
        notice = Notice(severity: .error, message: "\(title)：\(message)")
        alert = EditorAlert(title: title, message: message, retry: retry)
        announce("\(title)：\(message)")
    }

    private func announce(_ message: String) {
        NSAccessibility.post(
            element: NSApp as Any,
            notification: .announcementRequested,
            userInfo: [
                .announcement: message,
                .priority: NSAccessibilityPriorityLevel.high.rawValue,
            ]
        )
    }

    private func ratioUnit(for image: CGImage) -> (width: Int, height: Int)? {
        guard let target = cropRatio.pixelSize(imageWidth: image.width, imageHeight: image.height),
              target.width > 0, target.height > 0 else { return nil }
        let unit = CropMath.gcd(target.width, target.height)
        return (target.width / unit, target.height / unit)
    }

    private func clamp(_ value: Int, _ lower: Int, _ upper: Int) -> Int {
        Swift.min(Swift.max(value, lower), Swift.max(lower, upper))
    }

    private static func isSupportedImage(_ url: URL) -> Bool {
        guard url.isFileURL, FileManager.default.fileExists(atPath: url.path) else { return false }
        if let values = try? url.resourceValues(forKeys: [.isDirectoryKey]), values.isDirectory == true {
            return false
        }
        guard let type = UTType(filenameExtension: url.pathExtension) else { return false }
        return type.conforms(to: .image)
    }

    private static func formatLabel(_ image: LoadedImage) -> String {
        switch image.format {
        case .jpeg: return "JPEG"
        case .png: return "PNG"
        case .webp: return image.webpLossless ? "WebP（无损）" : "WebP"
        case .heif: return "HEIC"
        case .unknown: return "JPEG"
        }
    }
}
