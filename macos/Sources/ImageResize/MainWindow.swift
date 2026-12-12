import SwiftUI

/// 界面与编辑流程编排（对应 Win 版 MainWindow）。
struct MainWindowView: View {
    /// 命令行直接打开的图片路径（如 `ImageResize 图片路径`）。
    let initialPath: String?

    /// 当前编辑中的工作区图像（加载 → 剪裁/缩放循环替换）。
    @State private var current: CGImage?
    /// 本次加载的源图片信息。
    @State private var source: LoadedImage?
    @State private var sourcePath: String?
    @State private var busy = false
    @State private var mode: EditMode = .crop
    @State private var percent: Double = 50
    @State private var cropRatio: CropAspectRatio = .free
    @State private var cropNorm = CGRect(x: 0, y: 0, width: 1, height: 1)
    @State private var feedback: Feedback?

    private let fullRect = CGRect(x: 0, y: 0, width: 1, height: 1)

    enum EditMode: String, CaseIterable, Identifiable {
        case crop, resize, rotate
        var id: String { rawValue }
        var title: String {
            switch self {
            case .crop: return "剪裁"
            case .resize: return "缩放"
            case .rotate: return "旋转"
            }
        }
    }

    enum Severity { case info, success, error }

    struct Feedback: Equatable {
        let severity: Severity
        let message: String
    }

    var body: some View {
        VStack(spacing: 0) {
            canvas
            bottomPanel
        }
        .withWindowMaterial()
        .onAppear {
            if let path = initialPath, current == nil {
                loadAsync(path)
            }
        }
    }

    // ---------------------------------------------------------------- 画布

    private var canvas: some View {
        GeometryReader { geo in
            let fit = fittedRect(canvas: geo.size)
            ZStack {
                // 透明命中层接收拖放，让图片直接显示在窗口背景上。
                Color.clear.contentShape(Rectangle())
                if let cg = current {
                    Image(decorative: cg, scale: 1)
                        .resizable()
                        .frame(width: fit.width, height: fit.height)
                        .id(cg)
                } else {
                    Text(LiquidGlass.isAvailable ? "请选择或拖入一张图片" : "请选择一张图片开始")
                        .foregroundStyle(.secondary)
                }
                if current != nil && mode == .crop && !busy {
                    CropOverlay(imageRect: fit, cropNorm: $cropNorm, aspect: normalizedCropAspect)
                }
                if busy {
                    ProgressView().controlSize(.large)
                }
            }
            .dropDestination(for: URL.self) { urls, _ in
                guard let url = urls.first, url.isFileURL else { return false }
                loadAsync(url.path)
                return true
            }
        }
        .padding(EdgeInsets(top: 8, leading: 16, bottom: 8, trailing: 16))
        // 提示条只覆盖画布区，避免挡住底部控件或接管裁剪手势。
        .overlay(alignment: .bottomTrailing) {
            feedbackBanner
                .padding(.bottom, 8)
                .padding(.trailing, 8)
                .allowsHitTesting(false)
        }
    }

    // ---------------------------------------------------------------- 底部面板

    @ViewBuilder
    private var bottomPanel: some View {
        if LiquidGlass.isAvailable {
            panelContents
                .padding(16)
                .liquidGlassSurface(cornerRadius: 24)
                .frame(maxWidth: current == nil ? 460 : Self.panelMaxWidth + 32)
                .frame(maxWidth: .infinity)
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
        } else {
            panelContents
                .frame(maxWidth: Self.panelMaxWidth, alignment: .leading)
                .frame(maxWidth: .infinity, alignment: .center)
                .padding(EdgeInsets(top: 12, leading: 16, bottom: 14, trailing: 16))
                .overlay(alignment: .top) { Divider() }
        }
    }

    private var panelContents: some View {
        VStack(alignment: .leading, spacing: 10) {
            if LiquidGlass.isAvailable {
                HStack(spacing: 8) {
                    modeControls.frame(width: 232)
                    Spacer(minLength: 12)
                    fileControls
                }
                if current != nil {
                    Divider()
                    editControls
                    imageInfo
                }
            } else {
                imageInfo
                modeControls
                editControls
                fileControls
            }
        }
    }

    private var imageInfo: some View {
        Text(infoText)
            .font(.system(size: 12))
            .foregroundStyle(.secondary)
            .lineLimit(1)
    }

    @ViewBuilder
    private var editControls: some View {
        switch mode {
        case .crop:
            cropControls
        case .resize:
            resizeControls
        case .rotate:
            rotateControls
        }
    }

    private var fileControls: some View {
        HStack(spacing: 8) {
            panelButton("选择图片", prominent: LiquidGlass.isAvailable && current == nil, action: openPanel)
                .disabled(busy)
            panelButton("保存", prominent: !LiquidGlass.isAvailable || current != nil, action: saveAsync)
                .disabled(current == nil || busy)
        }
    }

    @ViewBuilder
    private var modeControls: some View {
        if LiquidGlass.isAvailable {
            Picker("编辑模式", selection: $mode) {
                ForEach(EditMode.allCases) { item in
                    Text(item.title).tag(item)
                }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .controlSize(.large)
            .disabled(busy)
        } else {
            HStack(spacing: 8) {
                ForEach(EditMode.allCases) { item in
                    Button(item.title) { mode = item }
                        .buttonStyle(ModeCellStyle(selected: mode == item))
                        .disabled(busy)
                }
            }
        }
    }

    @ViewBuilder
    private func panelButton(
        _ title: String,
        prominent: Bool = false,
        stretch: Bool = true,
        action: @escaping () -> Void
    ) -> some View {
        if LiquidGlass.isAvailable {
            let button = Button(action: action) {
                Text(title).fixedSize()
            }
            .controlSize(.large)
            if prominent {
                button.buttonStyle(.borderedProminent)
            } else {
                button.buttonStyle(.bordered)
            }
        } else {
            Button(title, action: action)
                .buttonStyle(PanelButtonStyle(prominent: prominent, stretch: stretch))
        }
    }

    private var cropControls: some View {
        let layout = LiquidGlass.isAvailable
            ? AnyLayout(HStackLayout(spacing: 12))
            : AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
        return layout {
            HStack(spacing: 5) {
                Text("比例").font(.system(size: 12)).foregroundStyle(.secondary)
                cropRatioControls
                Spacer(minLength: 0)
            }
            HStack(spacing: 8) {
                panelButton("全图", stretch: false) {
                    cropRatio = .free
                    resetCropSelection()
                }
                .disabled(current == nil || busy)
                panelButton("应用剪裁", prominent: true, action: applyCrop)
                    .disabled(current == nil || busy)
            }
        }
    }

    @ViewBuilder
    private var cropRatioControls: some View {
        if LiquidGlass.isAvailable {
            Picker("剪裁比例", selection: Binding(get: { cropRatio }, set: selectCropRatio)) {
                ForEach(CropAspectRatio.allCases) { ratio in
                    Text(ratio.title).tag(ratio)
                }
            }
            .pickerStyle(.segmented)
            .labelsHidden()
            .disabled(current == nil || busy)
        } else {
            ForEach(CropAspectRatio.allCases) { ratio in
                Button(ratio.title) { selectCropRatio(ratio) }
                    .buttonStyle(.plain)
                    .font(.system(size: 12))
                    .padding(.horizontal, 6)
                    .frame(height: 24)
                    .background(
                        cropRatio == ratio ? Color.accentColor.opacity(0.18) : Color.clear,
                        in: RoundedRectangle(cornerRadius: 5)
                    )
                    .disabled(current == nil || busy)
            }
        }
    }

    private var resizeControls: some View {
        let layout = LiquidGlass.isAvailable
            ? AnyLayout(HStackLayout(spacing: 12))
            : AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
        return layout {
            HStack(spacing: 8) {
                Text("比例").font(.system(size: 12)).foregroundStyle(.secondary)
                Slider(value: $percent, in: 10...100) { Text("缩放比例") }
                    .labelsHidden()
                    .disabled(current == nil || busy)
                Text("\(Int(percent))%")
                    .font(.system(size: 14))
                    .monospacedDigit()
                    .frame(minWidth: 46, alignment: .trailing)
            }
            HStack(spacing: 8) {
                ForEach([25, 50, 75], id: \.self) { p in
                    panelButton("\(p)%") { percent = Double(p) }
                        .disabled(current == nil || busy)
                }
            }
            panelButton("应用缩放", prominent: true, action: applyResize)
                .disabled(current == nil || busy)
        }
    }

    private var rotateControls: some View {
        HStack(spacing: 8) {
            panelButton("↺ 向左90°") { rotate(clockwise: false) }
                .disabled(current == nil || busy)
            panelButton("↻ 向右90°") { rotate(clockwise: true) }
                .disabled(current == nil || busy)
        }
    }

    @ViewBuilder
    private var feedbackBanner: some View {
        if let fb = feedback {
            let label = HStack(spacing: 6) {
                Circle().fill(fb.severity.color).frame(width: 8, height: 8)
                Text(fb.message)
                    .font(.system(size: 12))
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 7)

            Group {
                if LiquidGlass.isAvailable {
                    label.liquidGlassSurface(cornerRadius: 16)
                } else {
                    label.background(.thinMaterial, in: RoundedRectangle(cornerRadius: 6))
                        .overlay(
                            RoundedRectangle(cornerRadius: 6)
                                .strokeBorder(fb.severity.color.opacity(0.35), lineWidth: 1)
                        )
                        .shadow(color: .black.opacity(0.15), radius: 6, y: 2)
                }
            }
            .transition(.opacity)
        }
    }

    // ---------------------------------------------------------------- 信息行

    private var infoText: String {
        guard let bmp = current, let img = source else { return "请选择一张图片开始" }
        let label = Self.formatLabel(img)
        switch mode {
        case .crop:
            let cw = max(1, Int((cropNorm.width * CGFloat(bmp.width)).rounded()))
            let ch = max(1, Int((cropNorm.height * CGFloat(bmp.height)).rounded()))
            return "当前 \(bmp.width)×\(bmp.height) · 剪裁区域 \(cw)×\(ch) · 原图 \(img.sourceWidth)×\(img.sourceHeight) \(label)"
        case .resize:
            let p = Int(percent)
            let tw = ImageMath.targetSize(bmp.width, p)
            let th = ImageMath.targetSize(bmp.height, p)
            return "比例 \(p)%：\(bmp.width)×\(bmp.height) → \(tw)×\(th) · 原图 \(img.sourceWidth)×\(img.sourceHeight) \(label)"
        case .rotate:
            return "当前 \(bmp.width)×\(bmp.height) · 旋转90°会交换宽高 · 原图 \(img.sourceWidth)×\(img.sourceHeight) \(label)"
        }
    }

    private var normalizedCropAspect: CGFloat? {
        guard let bmp = current else { return nil }
        return cropRatio.normalizedAspect(imageWidth: bmp.width, imageHeight: bmp.height)
    }

    private static func formatLabel(_ img: LoadedImage) -> String {
        switch img.format {
        case .jpeg: return "JPEG"
        case .png: return "PNG"
        case .webp: return img.webpLossless ? "WebP(无损)" : "WebP"
        case .heif: return "HEIC"  // macOS 可保留原格式（Win 版回退 JPEG）
        case .unknown: return "JPEG"
        }
    }

    // ---------------------------------------------------------------- 加载

    private func openPanel() {
        guard let path = Panels.pickOpenImage() else { return }
        loadAsync(path)
    }

    private func loadAsync(_ path: String) {
        guard !busy else { return }
        busy = true
        feedback = nil
        Task {
            do {
                let img = try await Task.detached(priority: .userInitiated) {
                    try ImageLoader.load(path: path)
                }.value
                current = img.cgImage
                source = img
                sourcePath = path
                cropRatio = .free
                resetCropSelection()
            } catch {
                showFeedback("加载失败：\(error.localizedDescription)", .error, autoClose: false)
            }
            busy = false
        }
    }

    // ---------------------------------------------------------------- 剪裁 / 缩放

    private func applyCrop() {
        guard current != nil else { return }
        if cropNorm.width >= 0.999 && cropNorm.height >= 0.999 {
            showFeedback("选框已覆盖全图，无需剪裁", .info)
            return
        }
        let rect = cropNorm
        let ratio = cropRatio
        runImageOp("剪裁") { ImageOps.crop($0, rect, aspectRatio: ratio) }
    }

    private func applyResize() {
        guard current != nil else { return }
        let p = Int(percent)
        if p >= 100 {
            showFeedback("比例已是 100%，无需缩放", .info)
            return
        }
        runImageOp("缩放") { ImageOps.scaleByPercent($0, p) }
    }

    private func rotate(clockwise: Bool) {
        guard current != nil else { return }
        runImageOp(clockwise ? "顺时针旋转" : "逆时针旋转") {
            ImageOps.rotate($0, clockwise: clockwise)
        }
    }

    private func selectCropRatio(_ ratio: CropAspectRatio) {
        guard current != nil else { return }
        cropRatio = ratio
        resetCropSelection()
    }

    private func resetCropSelection() {
        guard let bmp = current else {
            cropNorm = fullRect
            return
        }
        cropNorm = cropRatio.centeredNorm(imageWidth: bmp.width, imageHeight: bmp.height)
    }

    private func runImageOp(_ name: String, _ op: @escaping (CGImage) -> CGImage) {
        guard let bmp = current, !busy else { return }
        busy = true
        Task {
            let next = await Task.detached(priority: .userInitiated) { op(bmp) }.value
            current = next
            resetCropSelection()
            showFeedback("\(name)完成：\(next.width)×\(next.height)", .success)
            busy = false
        }
    }

    // ---------------------------------------------------------------- 保存

    private func saveAsync() {
        guard let bmp = current, let img = source, !busy else { return }

        // 保存保持原格式：HEIC 源直接保留（Win 版回退 JPEG）
        let (choiceLabel, ext): (String, String)
        switch img.format {
        case .png: choiceLabel = "PNG 图片"; ext = "png"
        case .webp: choiceLabel = "WebP 图片"; ext = "webp"
        case .heif: choiceLabel = "HEIC 图片"; ext = "heic"
        case .jpeg, .unknown: choiceLabel = "JPEG 图片"; ext = "jpg"
        }

        guard let path = Panels.pickSavePath(sourcePath: sourcePath, ext: ext, label: choiceLabel) else { return }

        busy = true
        Task {
            do {
                // 恒定压缩率编码：与源图保持相同的每像素字节
                let encoded = try await Task.detached(priority: .userInitiated) {
                    try ImageEncoder.encode(
                        bmp,
                        sourceKind: img.format,
                        sourceFileBytes: img.sourceFileBytes,
                        sourcePixels: Int64(img.sourceWidth) * Int64(img.sourceHeight),
                        sourceWebpLossless: img.webpLossless
                    )
                }.value
                try encoded.data.write(to: URL(fileURLWithPath: path))
                let kb = (encoded.data.count + 1023) / 1024
                showFeedback("已保存：\(path)（\(kb) KB）", .success)
            } catch {
                showFeedback("保存失败：\(error.localizedDescription)", .error, autoClose: false)
            }
            busy = false
        }
    }

    // ---------------------------------------------------------------- 反馈与布局

    private func showFeedback(_ message: String, _ severity: Severity, autoClose: Bool = true) {
        let fb = Feedback(severity: severity, message: message)
        feedback = fb
        guard autoClose else { return }
        DispatchQueue.main.asyncAfter(deadline: .now() + 4) {
            if feedback == fb { feedback = nil }
        }
    }

    /// 画布四周留边：边框白线 + 描边会向选框外扩约 3pt，若图像铺满画布，
    /// 外扩部分会恰好落在覆盖层边界上被裁切（表现为左右或上下边框"缺半条"）。
    private static let canvasInset: CGFloat = 12

    /// 底部面板内容的最大宽度：窗口再宽也不把按钮拉成一整条超长条，
    /// 与 Windows 版底部面板的 `MaxWidth=720` 对齐；窗口更窄时自然退化为满宽。
    private static let panelMaxWidth: CGFloat = 720

    /// 计算位图在画布中的实际显示区域（fitCenter + 四周留边），同步给剪裁覆盖层。
    private func fittedRect(canvas size: CGSize) -> CGRect {
        guard let bmp = current, size.width > 0, size.height > 0 else { return .zero }
        let availW = max(1, size.width - 2 * Self.canvasInset)
        let availH = max(1, size.height - 2 * Self.canvasInset)
        let scale = min(availW / CGFloat(bmp.width), availH / CGFloat(bmp.height))
        let w = CGFloat(bmp.width) * scale
        let h = CGFloat(bmp.height) * scale
        return CGRect(x: (size.width - w) / 2, y: (size.height - h) / 2, width: w, height: h)
    }
}

extension MainWindowView.Severity {
    var color: Color {
        switch self {
        case .info: return .blue
        case .success: return .green
        case .error: return .red
        }
    }
}

// MARK: - 底部面板控件样式

/// 底部面板里的块状按钮：拉伸版占满同行可用宽度，非拉伸版按内容宽度。
/// 观感对齐 Windows 版底部整行按钮（圆角矩形 + 细描边，主操作使用强调色）。
private struct PanelButtonStyle: ButtonStyle {
    var prominent = false
    var stretch = true

    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 13))
            .lineLimit(1)
            .foregroundStyle(foregroundColor)
            .padding(.horizontal, stretch ? 0 : 14)
            .frame(maxWidth: stretch ? .infinity : nil, minHeight: 30)
            .contentShape(Rectangle())
            .background(
                RoundedRectangle(cornerRadius: 7)
                    .fill(backgroundColor(pressed: configuration.isPressed))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 7)
                    .strokeBorder(borderColor, lineWidth: 1)
            )
    }

    private func backgroundColor(pressed: Bool) -> Color {
        guard isEnabled else { return Color.primary.opacity(0.04) }
        if prominent { return Color.accentColor.opacity(pressed ? 0.85 : 1) }
        return Color.primary.opacity(pressed ? 0.14 : 0.07)
    }

    private var foregroundColor: Color {
        guard isEnabled else { return .secondary }
        return prominent ? .white : .primary
    }

    private var borderColor: Color {
        if prominent { return .clear }
        return Color.primary.opacity(isEnabled ? 0.12 : 0.06)
    }
}

/// 模式切换的三等分按钮：选中项用强调色底 + 强调色文字，
/// 对应 Windows 版三列 RadioButton / Android 版 RadioGroup 的观感。
private struct ModeCellStyle: ButtonStyle {
    var selected = false

    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 13, weight: selected ? .semibold : .regular))
            .lineLimit(1)
            .foregroundStyle(textColor)
            .frame(maxWidth: .infinity, minHeight: 30)
            .contentShape(Rectangle())
            .background(
                RoundedRectangle(cornerRadius: 7)
                    .fill(fillColor(pressed: configuration.isPressed))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 7)
                    .strokeBorder(strokeColor, lineWidth: 1)
            )
    }

    private var textColor: Color {
        if !isEnabled { return .secondary }
        return selected ? .accentColor : .primary
    }

    private func fillColor(pressed: Bool) -> Color {
        if selected { return Color.accentColor.opacity(isEnabled ? 0.15 : 0.08) }
        return Color.primary.opacity(pressed ? 0.12 : 0.05)
    }

    private var strokeColor: Color {
        selected
            ? Color.accentColor.opacity(isEnabled ? 0.35 : 0.2)
            : Color.primary.opacity(0.10)
    }
}
