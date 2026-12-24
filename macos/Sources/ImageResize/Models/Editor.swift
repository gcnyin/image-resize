import SwiftUI

struct Revision {
    let image: CGImage
    let id = UUID()
}

struct EditHistory {
    private(set) var current: Revision
    private var past: [Revision] = []
    private var future: [Revision] = []

    init(_ image: CGImage) { current = Revision(image: image) }
    var canUndo: Bool { !past.isEmpty }
    var canRedo: Bool { !future.isEmpty }

    mutating func commit(_ image: CGImage) {
        guard image !== current.image else { return }
        past.append(current)
        // 大图旋转会产生新位图，限制撤销栈的内存占用。
        while past.count > 1 && past.reduce(0, { $0 + $1.image.bytesPerRow * $1.image.height }) > 192 * 1024 * 1024 {
            past.removeFirst()
        }
        if past.count > 30 { past.removeFirst() }
        future.removeAll()
        current = Revision(image: image)
    }

    mutating func undo() {
        guard let previous = past.popLast() else { return }
        future.append(current)
        current = previous
    }

    mutating func redo() {
        guard let next = future.popLast() else { return }
        past.append(current)
        current = next
    }
}

extension LoadedImage {
    var output: (name: String, ext: String) {
        switch format {
        case .png: return ("PNG", "png")
        case .webp: return (webpLossless ? "WebP（无损）" : "WebP", "webp")
        case .heif: return ("HEIC", "heic")
        case .jpeg, .unknown: return ("JPEG", "jpg")
        }
    }
}

@MainActor
final class Editor: ObservableObject {
    enum Tool { case crop, resize }
    @Published private(set) var history: EditHistory?
    @Published private(set) var source: LoadedImage?
    @Published private(set) var url: URL?
    @Published var tool = Tool.crop
    @Published var inspectorVisible = true
    @Published var ratio = CropAspectRatio.free { didSet { resetSelection() } }
    @Published var selection = CGRect(x: 0, y: 0, width: 1, height: 1)
    @Published var percent = 50.0
    @Published var activity: String?
    @Published var errorMessage: String?
    @Published var replacement: URL?
    @Published var exportedURL: URL?
    private var savedID: UUID?

    var image: CGImage? { history?.current.image }
    var busy: Bool { activity != nil }
    var ready: Bool { image != nil && !busy }
    var modified: Bool { history?.current.id != savedID }
    var canUndo: Bool { !busy && history?.canUndo == true }
    var canRedo: Bool { !busy && history?.canRedo == true }

    var target: CGSize {
        guard let image else { return .zero }
        switch tool {
        case .crop: return ImageOps.cropRect(image, selection, aspectRatio: ratio).size
        case .resize:
            return CGSize(width: ImageMath.targetSize(image.width, Int(percent)),
                          height: ImageMath.targetSize(image.height, Int(percent)))
        }
    }

    var canApply: Bool {
        guard ready, let image else { return false }
        return target != CGSize(width: image.width, height: image.height)
    }

    func open() {
        if let path = Panels.pickOpenImage() { requestOpen(URL(fileURLWithPath: path)) }
    }

    func requestOpen(_ url: URL) {
        guard url.isFileURL, !busy else { return }
        if modified { replacement = url } else { load(url) }
    }

    func load(_ file: URL) {
        guard !busy else { return }
        activity = "正在打开图片…"
        Task {
            defer { activity = nil }
            do {
                let loaded = try await Task.detached(priority: .userInitiated) {
                    try ImageLoader.load(path: file.path)
                }.value
                source = loaded
                url = file
                history = EditHistory(loaded.cgImage)
                savedID = history?.current.id
                exportedURL = nil
                ratio = .free
                percent = 50
                tool = .crop
                inspectorVisible = true
                NSDocumentController.shared.noteNewRecentDocumentURL(file)
            } catch { errorMessage = "无法打开“\(file.lastPathComponent)”。\n\(error.localizedDescription)" }
        }
    }

    func resetSelection() {
        guard let image else { return }
        selection = ratio.centeredNorm(imageWidth: image.width, imageHeight: image.height)
    }

    func undo() {
        guard canUndo else { return }
        history?.undo()
        resetSelection()
        exportedURL = nil
    }

    func redo() {
        guard canRedo else { return }
        history?.redo()
        resetSelection()
        exportedURL = nil
    }

    func apply() {
        guard canApply else { return }
        switch tool {
        case .crop:
            edit("正在裁剪…") { [selection, ratio] in ImageOps.crop($0, selection, aspectRatio: ratio) }
        case .resize:
            edit("正在缩放…") { [percent] in ImageOps.scaleByPercent($0, Int(percent)) }
        }
    }

    func rotate(clockwise: Bool) {
        edit("正在旋转…") { ImageOps.rotate($0, clockwise: clockwise) }
    }

    private func edit(_ label: String, operation: @escaping @Sendable (CGImage) -> CGImage) {
        guard let image, !busy else { return }
        activity = label
        Task {
            let result = await Task.detached(priority: .userInitiated) { operation(image) }.value
            history?.commit(result)
            resetSelection()
            exportedURL = nil
            activity = nil
        }
    }

    func export() {
        guard ready, let image, let source,
              let path = Panels.pickSavePath(sourcePath: url?.path, ext: source.output.ext,
                                              label: source.output.name + " 图片") else { return }
        let destination = URL(fileURLWithPath: path)
        activity = "正在导出…"
        Task {
            defer { activity = nil }
            do {
                try await Task.detached(priority: .userInitiated) {
                    let encoded = try ImageEncoder.encode(image, sourceKind: source.format,
                        sourceFileBytes: source.sourceFileBytes,
                        sourcePixels: Int64(source.sourceWidth) * Int64(source.sourceHeight),
                        sourceWebpLossless: source.webpLossless)
                    try encoded.data.write(to: destination, options: .atomic)
                }.value
                savedID = history?.current.id
                exportedURL = destination
            } catch { errorMessage = "无法导出图片。\n\(error.localizedDescription)" }
        }
    }
}
