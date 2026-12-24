import AppKit
import SwiftUI

/// 主窗口：左侧画布、右侧检查器、底部状态栏；主要命令同时出现在工具栏与菜单栏。
struct MainWindowView: View {
    @ObservedObject var model: EditorModel
    let initialPath: String?

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                CanvasView(model: model)
                    .frame(minWidth: 380, maxWidth: .infinity, maxHeight: .infinity)
                if model.showInspector {
                    Divider()
                    InspectorView(model: model)
                        .frame(width: 276)
                }
            }
            Divider()
            StatusBarView(model: model)
        }
        .frame(minWidth: 680, minHeight: 500)
        .background {
            WindowAccessor(model: model)
                .frame(width: 0, height: 0)
        }
        .toolbar {
            ToolbarItem(placement: .navigation) {
                Button {
                    model.requestOpenImage()
                } label: {
                    Label("打开…", systemImage: "folder")
                }
                .labelStyle(.titleAndIcon)
                .help("打开一张图片（⌘O）")
                .disabled(!model.canOpen)
            }

            ToolbarItemGroup(placement: .automatic) {
                Menu {
                    Button("实际大小") { model.zoomToActualSize() }
                    Button("适合窗口") { model.zoomToFit() }
                    Divider()
                    Button("放大") { model.zoomIn() }
                    Button("缩小") { model.zoomOut() }
                } label: {
                    Label(model.zoomTitle, systemImage: "magnifyingglass")
                }
                .labelStyle(.titleAndIcon)
                .help("视图缩放（不改变导出尺寸）")
                .disabled(!model.hasImage)

                Button {
                    model.toggleInspector()
                } label: {
                    Label(
                        model.showInspector ? "隐藏检查器" : "显示检查器",
                        systemImage: "sidebar.right"
                    )
                }
                .labelStyle(.titleAndIcon)
                .help(model.showInspector ? "隐藏检查器（⌥⌘I）" : "显示检查器（⌥⌘I）")
            }

            ToolbarItem(placement: .primaryAction) {
                Button {
                    model.requestExport()
                } label: {
                    Label("导出…", systemImage: "square.and.arrow.up")
                }
                .labelStyle(.titleAndIcon)
                .buttonStyle(.borderedProminent)
                .disabled(!model.canExport)
                .help("导出一份副本，不修改原文件（⇧⌘E）")
            }
        }
        .onAppear {
            model.start(with: initialPath)
        }
        .onOpenURL { url in
            model.handleOpenURL(url)
        }
        .alert(item: $model.alert) { alert in
            if let retry = alert.retry {
                return Alert(
                    title: Text(alert.title),
                    message: Text(alert.message),
                    primaryButton: .default(Text("重试")) {
                        model.retry(retry)
                    },
                    secondaryButton: .cancel(Text("取消"))
                )
            }
            return Alert(
                title: Text(alert.title),
                message: Text(alert.message),
                dismissButton: .default(Text("好"))
            )
        }
    }
}

private struct StatusBarView: View {
    @ObservedObject var model: EditorModel

    var body: some View {
        HStack(spacing: 8) {
            if let notice = model.notice {
                Image(systemName: notice.severity.systemImage)
                    .foregroundStyle(notice.severity.color)
                    .accessibilityHidden(true)
                Text(notice.message)
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .help(notice.message)
                if let url = notice.revealURL {
                    Button("在 Finder 中显示") {
                        model.revealInFinder(url)
                    }
                    .buttonStyle(.link)
                }
            } else {
                Text(model.infoText)
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .help(model.infoText)
            }

            Spacer(minLength: 12)

            if let operation = model.operationLabel {
                ProgressView()
                    .controlSize(.small)
                    .accessibilityHidden(true)
                Text(operation)
                    .lineLimit(1)
            }
        }
        .font(.callout)
        .foregroundStyle(.secondary)
        .padding(.horizontal, 12)
        .frame(minHeight: 30)
        .background(Color(nsColor: .windowBackgroundColor))
        .accessibilityElement(children: .contain)
    }
}
