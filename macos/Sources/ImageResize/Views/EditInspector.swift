import SwiftUI

struct EditInspector: View {
    @ObservedObject var editor: Editor

    var body: some View {
        VStack(spacing: 0) {
            Picker("工具", selection: $editor.tool) {
                Text("裁剪").tag(Editor.Tool.crop)
                Text("缩放").tag(Editor.Tool.resize)
            }.labelsHidden().pickerStyle(.segmented).controlSize(.large).padding(16)
            Form {
                if editor.tool == .crop {
                    Section("裁剪区域") {
                        Picker("宽高比", selection: $editor.ratio) {
                            ForEach(CropAspectRatio.allCases) { item in Text(item.title).tag(item) }
                        }
                        dimensions("选区", editor.target)
                        Button("选择全图") { editor.ratio = .free }
                            .disabled(editor.ratio == .free && !editor.canApply)
                    }
                } else {
                    Section("等比缩放") {
                        LabeledContent("缩放比例") {
                            Stepper("\(Int(editor.percent))%", value: $editor.percent, in: 10...100)
                        }
                        Slider(value: $editor.percent, in: 10...100, step: 1) { Text("缩放比例") }
                            .labelsHidden()
                        HStack {
                            ForEach([25, 50, 75], id: \.self) { value in
                                Button { editor.percent = Double(value) } label: {
                                    Text("\(value)%").frame(maxWidth: .infinity)
                                }
                            }
                        }.buttonStyle(.bordered)
                        dimensions("缩放后", editor.target)
                    }
                }
                Button(action: editor.apply) {
                    Text(editor.tool == .crop ? "应用裁剪" : "应用缩放").frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent).controlSize(.large)
                .disabled(!editor.canApply).help("应用编辑 (⌘↩)")
                .listRowInsets(EdgeInsets()).listRowBackground(Color.clear)

                if let source = editor.source {
                    Section("原图信息") {
                        LabeledContent("格式", value: source.output.name)
                        dimensions("尺寸", CGSize(width: source.sourceWidth, height: source.sourceHeight))
                        LabeledContent("大小", value: ByteCountFormatter.string(fromByteCount: source.sourceFileBytes, countStyle: .file))
                    }
                    if max(source.sourceWidth, source.sourceHeight) > ImageLoader.maxWorkDim {
                        Text("已将工作图的长边缩小至 4096 像素。").foregroundStyle(.secondary)
                    }
                }
            }.formStyle(.grouped).monospacedDigit()
        }.disabled(editor.busy)
    }

    private func dimensions(_ label: String, _ size: CGSize) -> some View {
        LabeledContent(label, value: "\(Int(size.width)) × \(Int(size.height)) px")
    }
}
