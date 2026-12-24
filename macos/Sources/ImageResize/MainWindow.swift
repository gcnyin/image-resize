import SwiftUI

struct MainWindowView: View {
    @StateObject private var editor = Editor()
    @State private var targeted = false
    @MainActor private static var initialPath = CommandLine.arguments.dropFirst().first

    var body: some View {
        workspace
            .navigationTitle(editor.url?.lastPathComponent ?? "图片工具")
            .toolbar { toolbar }
            .focusedSceneObject(editor)
            .onOpenURL { editor.requestOpen($0) }
            .onAppear {
                guard let path = Self.initialPath else { return }
                Self.initialPath = nil
                if !path.hasPrefix("-"), FileManager.default.fileExists(atPath: path) {
                    editor.requestOpen(URL(fileURLWithPath: path))
                }
            }
            .alert("操作失败", isPresented: Binding(
                get: { editor.errorMessage != nil }, set: { if !$0 { editor.errorMessage = nil } }
            )) { Button("好") {} } message: { Text(editor.errorMessage ?? "") }
            .alert("放弃尚未导出的更改？", isPresented: Binding(
                get: { editor.replacement != nil }, set: { if !$0 { editor.replacement = nil } }
            ), presenting: editor.replacement) { file in
                Button("放弃并打开", role: .destructive) { editor.load(file) }
                Button("取消", role: .cancel) {}
            } message: { file in Text("打开“\(file.lastPathComponent)”会替换当前图片。") }
    }

    @ViewBuilder private var workspace: some View {
        if #available(macOS 14, *) {
            canvas.inspector(isPresented: Binding(
                get: { editor.image != nil && editor.inspectorVisible },
                set: { editor.inspectorVisible = $0 }
            )) {
                EditInspector(editor: editor)
                    .inspectorColumnWidth(min: 262, ideal: 286, max: 350)
            }
        } else {
            HStack(spacing: 0) {
                canvas
                if editor.image != nil && editor.inspectorVisible {
                    Divider()
                    EditInspector(editor: editor).frame(width: 280)
                }
            }
        }
    }

    @ToolbarContentBuilder private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .navigation) {
            Button(action: editor.open) { Label("打开图片", systemImage: "folder") }
                .help("打开图片 (⌘O)").disabled(editor.busy)
        }
        if editor.image != nil {
            ToolbarItemGroup(placement: .principal) {
                Button(action: editor.undo) { Label("撤销", systemImage: "arrow.uturn.backward") }
                    .help("撤销 (⌘Z)").disabled(!editor.canUndo)
                Button(action: editor.redo) { Label("重做", systemImage: "arrow.uturn.forward") }
                    .help("重做 (⇧⌘Z)").disabled(!editor.canRedo)
                Divider()
                Button { editor.rotate(clockwise: false) } label: {
                    Label("向左旋转", systemImage: "rotate.left")
                }.help("向左旋转 90° (⌘L)").disabled(editor.busy)
                Button { editor.rotate(clockwise: true) } label: {
                    Label("向右旋转", systemImage: "rotate.right")
                }.help("向右旋转 90° (⌘R)").disabled(editor.busy)
            }
            ToolbarItem(placement: .primaryAction) {
                Button(action: editor.export) {
                    Label("导出", systemImage: "square.and.arrow.up").labelStyle(.titleAndIcon)
                }.help("导出已应用的更改 (⌘S)").disabled(editor.busy)
            }
            ToolbarItem(placement: .automatic) {
                Button { editor.inspectorVisible.toggle() } label: {
                    Label("检查器", systemImage: "sidebar.right")
                }.help(editor.inspectorVisible ? "隐藏检查器" : "显示检查器")
                .keyboardShortcut("i", modifiers: [.option, .command])
            }
        }
    }

    private var canvas: some View {
        VStack(spacing: 0) {
            ZStack {
                Color(nsColor: .windowBackgroundColor)
                if let image = editor.image {
                    ImageCanvas(image: image, editor: editor)
                } else if !editor.busy {
                    VStack(spacing: 12) {
                        Image(systemName: "photo.on.rectangle.angled")
                            .font(.system(size: 60, weight: .light))
                            .symbolRenderingMode(.hierarchical)
                            .foregroundStyle(Color.accentColor)
                            .accessibilityHidden(true)
                        Text("拖入一张图片").font(.title2.bold())
                        Text("支持 JPEG、PNG、WebP 和 HEIC").foregroundStyle(.secondary)
                        Button("打开图片…", action: editor.open)
                            .controlSize(.large).buttonStyle(.borderedProminent).padding(.top, 8)
                    }
                }
                if let activity = editor.activity {
                    ProgressView(activity).padding(20).background(.regularMaterial, in: RoundedRectangle(cornerRadius: 16))
                }
            }
            .overlay {
                if targeted {
                    RoundedRectangle(cornerRadius: 14).strokeBorder(Color.accentColor, lineWidth: 3)
                        .padding(8).allowsHitTesting(false)
                }
            }
            .dropDestination(for: URL.self) { urls, _ in
                guard !editor.busy, let file = urls.first, file.isFileURL else { return false }
                editor.requestOpen(file)
                return true
            } isTargeted: { targeted = $0 }
            if let image = editor.image {
                Divider()
                HStack {
                    Text("\(image.width, format: .number.grouping(.never)) × \(image.height, format: .number.grouping(.never)) 像素")
                    Spacer()
                    if let file = editor.exportedURL {
                        Button("已导出 · 在访达中显示") {
                            NSWorkspace.shared.activateFileViewerSelecting([file])
                        }.buttonStyle(.link)
                    } else if editor.modified {
                        Text("尚未导出")
                    }
                }.font(.callout).foregroundStyle(.secondary).padding(.horizontal, 16).frame(height: 34)
            }
        }
    }
}

private struct ImageCanvas: View {
    let image: CGImage
    @ObservedObject var editor: Editor

    var body: some View {
        GeometryReader { geo in
            // 在 Canvas 内侧留出手柄和描边的绘制空间。
            let scale = min(max(1, geo.size.width - 52) / CGFloat(image.width),
                            max(1, geo.size.height - 52) / CGFloat(image.height))
            let size = CGSize(width: CGFloat(image.width) * scale, height: CGFloat(image.height) * scale)
            let rect = CGRect(x: (geo.size.width - size.width) / 2, y: (geo.size.height - size.height) / 2,
                              width: size.width, height: size.height)
            ZStack {
                Image(decorative: image, scale: 1).resizable().interpolation(.high)
                    .frame(width: size.width, height: size.height)
                    .shadow(color: .black.opacity(0.16), radius: 6, y: 2)
                    .accessibilityElement().accessibilityLabel(editor.url?.lastPathComponent ?? "图片")
                if editor.inspectorVisible && editor.tool == .crop && !editor.busy {
                    CropOverlay(imageRect: rect, cropNorm: $editor.selection,
                                aspect: editor.ratio.normalizedAspect(imageWidth: image.width, imageHeight: image.height))
                }
            }.frame(width: geo.size.width, height: geo.size.height)
        }
    }
}
