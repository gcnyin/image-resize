import CoreGraphics

/// 当前裁剪选区：归一化矩形放到多大，以及锁定的比例。
struct CropSelection: Equatable {
    var rect: CGRect
    var ratio: CropAspectRatio

    static let full = CropSelection(
        rect: CGRect(x: 0, y: 0, width: 1, height: 1),
        ratio: .free
    )
}

/// 一次已应用的图片编辑，只保存重放所需的参数，避免历史栈囤积整张位图。
enum EditOperation: Equatable {
    case crop(rect: CGRect, ratio: CropAspectRatio)
    case resize(percent: Int)
    case rotate(clockwise: Bool)

    /// 用在“撤销/重做”菜单和状态反馈里的短名称。
    var title: String {
        switch self {
        case .crop: return "裁剪"
        case .resize: return "缩放"
        case .rotate: return "旋转"
        }
    }

    func apply(to image: CGImage) -> CGImage {
        switch self {
        case .crop(let rect, let ratio):
            return ImageOps.crop(image, rect, aspectRatio: ratio)
        case .resize(let percent):
            return ImageOps.scaleByPercent(image, percent)
        case .rotate(let clockwise):
            return ImageOps.rotate(image, clockwise: clockwise)
        }
    }

    /// 操作完成后的裁剪选区。缩放不改变归一化选区，旋转会让选区跟着图片转，
    /// 这样换模式或继续编辑时不会悄悄丢掉用户尚未应用的选区。
    func selection(after selection: CropSelection) -> CropSelection {
        switch self {
        case .crop:
            return CropSelection(
                rect: CGRect(x: 0, y: 0, width: 1, height: 1),
                ratio: selection.ratio
            )
        case .resize:
            return selection
        case .rotate(let clockwise):
            return CropSelection(
                rect: Self.rotatedNormalizedRect(selection.rect, clockwise: clockwise),
                ratio: selection.ratio.rotated(clockwise: clockwise)
            )
        }
    }

    /// 把 [0,1] 坐标系里的矩形顺时针或逆时针转 90°，仍返回归一化矩形。
    static func rotatedNormalizedRect(_ rect: CGRect, clockwise: Bool) -> CGRect {
        if clockwise {
            return CGRect(
                x: 1 - rect.maxY,
                y: rect.minX,
                width: rect.height,
                height: rect.width
            )
        }
        return CGRect(
            x: rect.minY,
            y: 1 - rect.maxX,
            width: rect.height,
            height: rect.width
        )
    }
}

/// 历史记录不仅保存操作，还保存操作前后的选区，撤销/重做能同时恢复当时的上下文。
struct EditRecord: Equatable {
    let operation: EditOperation
    let selectionBefore: CropSelection
    let selectionAfter: CropSelection
}

/// 与界面无关的编辑历史。正常编辑时逐条记录，撤销后重做，导出时记录干净的基线。
struct EditHistory: Equatable {
    private(set) var undoStack: [EditRecord] = []
    private(set) var redoStack: [EditRecord] = []
    /// 最近一次载入或导出时对应的操作序列；用值比较判断是否还有未导出的更改。
    private(set) var exportedOperations: [EditOperation] = []

    var canUndo: Bool { !undoStack.isEmpty }
    var canRedo: Bool { !redoStack.isEmpty }
    var undoTitle: String? { undoStack.last?.operation.title }
    var redoTitle: String? { redoStack.last?.operation.title }
    var operations: [EditOperation] { undoStack.map(\.operation) }
    var isDirty: Bool { operations != exportedOperations }

    mutating func reset() {
        undoStack.removeAll()
        redoStack.removeAll()
        exportedOperations.removeAll()
    }

    mutating func record(_ record: EditRecord) {
        undoStack.append(record)
        redoStack.removeAll()
    }

    mutating func markExported() {
        exportedOperations = operations
    }

    mutating func undo() -> EditRecord? {
        guard let record = undoStack.popLast() else { return nil }
        redoStack.append(record)
        return record
    }

    mutating func redo() -> EditRecord? {
        guard let record = redoStack.popLast() else { return nil }
        undoStack.append(record)
        return record
    }
}
