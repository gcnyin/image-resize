import SwiftUI

struct InspectorView: View {
    @ObservedObject var model: EditorModel

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text("检查器")
                    .font(.headline)

                if model.current == nil {
                    Text("打开图片后，可在这里调整裁剪、缩放和旋转。")
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                } else {
                    Picker("编辑模式", selection: modeBinding) {
                        ForEach(EditMode.allCases) { mode in
                            Text(mode.title).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)
                    .labelsHidden()
                    .disabled(model.busy)

                    Divider()

                    switch model.mode {
                    case .crop:
                        CropInspector(model: model)
                    case .resize:
                        ResizeInspector(model: model)
                    case .rotate:
                        RotateInspector(model: model)
                    }
                }
            }
            .padding(16)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(nsColor: .controlBackgroundColor))
        .accessibilityLabel("编辑检查器")
    }

    private var modeBinding: Binding<EditMode> {
        Binding(
            get: { model.mode },
            set: { model.selectMode($0) }
        )
    }
}

private struct CropInspector: View {
    @ObservedObject var model: EditorModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("裁剪")
                .font(.headline)

            HStack {
                Text("比例")
                Spacer()
                Picker("裁剪比例", selection: ratioBinding) {
                    ForEach(CropAspectRatio.allCases) { ratio in
                        Text(ratio.title).tag(ratio)
                    }
                }
                .labelsHidden()
                .frame(width: 120)
                .disabled(model.busy)
            }

            Text("选区位置和尺寸（像素）")
                .font(.caption)
                .foregroundStyle(.secondary)

            CropFieldsView(model: model)

            HStack {
                Button("重置选区") {
                    model.resetCropSelection()
                }
                .disabled(model.busy)
                Spacer()
                Button("应用裁剪") {
                    model.applyCrop()
                }
                .disabled(model.current == nil || model.busy)
            }

            Text("当前图片 \(currentSizeText)")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
    }

    private var ratioBinding: Binding<CropAspectRatio> {
        Binding(
            get: { model.cropRatio },
            set: { model.selectCropRatio($0) }
        )
    }

    private var currentSizeText: String {
        guard let current = model.current else { return "—" }
        return "\(current.width)×\(current.height)"
    }
}

private struct CropFieldsView: View {
    @ObservedObject var model: EditorModel

    var body: some View {
        Grid(alignment: .leading, horizontalSpacing: 8, verticalSpacing: 8) {
            GridRow {
                Text("X")
                field("X", value: xBinding, accessibilityLabel: "水平位置，像素")
                Text("Y")
                field("Y", value: yBinding, accessibilityLabel: "垂直位置，像素")
            }
            GridRow {
                Text("宽")
                field("宽", value: widthBinding, accessibilityLabel: "选区宽度，像素")
                Text("高")
                field("高", value: heightBinding, accessibilityLabel: "选区高度，像素")
            }
        }
        .disabled(model.busy)
    }

    @ViewBuilder
    private func field(
        _ title: String,
        value: Binding<Int>,
        accessibilityLabel: String
    ) -> some View {
        TextField(title, value: value, format: .number)
            .textFieldStyle(.roundedBorder)
            .multilineTextAlignment(.trailing)
            .frame(width: 64)
            .accessibilityLabel(accessibilityLabel)
    }

    private var xBinding: Binding<Int> {
        Binding(get: { model.cropPixelRect.x }, set: { model.setCropX($0) })
    }
    private var yBinding: Binding<Int> {
        Binding(get: { model.cropPixelRect.y }, set: { model.setCropY($0) })
    }
    private var widthBinding: Binding<Int> {
        Binding(get: { model.cropPixelRect.width }, set: { model.setCropWidth($0) })
    }
    private var heightBinding: Binding<Int> {
        Binding(get: { model.cropPixelRect.height }, set: { model.setCropHeight($0) })
    }
}

private struct ResizeInspector: View {
    @ObservedObject var model: EditorModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("缩放")
                .font(.headline)

            HStack(spacing: 8) {
                Text("输出比例")
                Slider(value: percentBinding, in: 10...100, step: 1) {
                    Text("输出比例")
                }
                .labelsHidden()
                .disabled(model.busy)
                TextField("百分比", value: percentIntBinding, format: .number)
                    .textFieldStyle(.roundedBorder)
                    .multilineTextAlignment(.trailing)
                    .frame(width: 52)
                    .accessibilityLabel("输出比例，百分比")
                    .disabled(model.busy)
                Text("%")
            }

            HStack {
                ForEach([25, 50, 75], id: \.self) { value in
                    Button("\(value)%") {
                        model.setPercent(value)
                    }
                    .disabled(model.busy)
                }
            }

            Text(outputText)
                .font(.callout)
                .foregroundStyle(.secondary)

            Button("应用缩放") {
                model.applyResize()
            }
            .disabled(model.current == nil || model.busy)
        }
    }

    private var outputText: String {
        guard let size = model.targetPixelSize else { return "输出 —" }
        return "输出 \(size.width)×\(size.height) 像素"
    }

    private var percentBinding: Binding<Double> {
        Binding(
            get: { Double(model.percent) },
            set: { model.setPercent(Int($0.rounded())) }
        )
    }

    private var percentIntBinding: Binding<Int> {
        Binding(
            get: { model.percent },
            set: { model.setPercent($0) }
        )
    }
}

private struct RotateInspector: View {
    @ObservedObject var model: EditorModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text("旋转")
                .font(.headline)

            VStack(alignment: .leading, spacing: 8) {
                Button {
                    model.rotate(clockwise: false)
                } label: {
                    Label("向左旋转 90°", systemImage: "rotate.left")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .disabled(model.busy)

                Button {
                    model.rotate(clockwise: true)
                } label: {
                    Label("向右旋转 90°", systemImage: "rotate.right")
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                .disabled(model.busy)
            }
            .buttonStyle(.bordered)

            Text("旋转会立即应用，并可在“编辑”菜单中撤销。")
                .font(.caption)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}
