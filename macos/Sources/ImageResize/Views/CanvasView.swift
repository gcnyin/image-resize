import AppKit
import SwiftUI

struct CanvasView: View {
    @ObservedObject var model: EditorModel
    @State private var isDropTargeted = false

    private static let margin: CGFloat = 16

    var body: some View {
        GeometryReader { geometry in
            let viewport = geometry.size
            ZStack {
                Color(nsColor: .windowBackgroundColor)
                if let image = model.current {
                    zoomableImage(image, viewport: viewport)
                } else {
                    emptyState
                }
                if model.busy {
                    progressOverlay
                }
                if isDropTargeted {
                    dropOverlay
                }
            }
            .frame(width: viewport.width, height: viewport.height)
            .onAppear {
                model.updateViewport(viewport)
                model.refreshBackingScale()
            }
            .onChange(of: viewport) { newValue in
                model.updateViewport(newValue)
                model.refreshBackingScale()
            }
            .dropDestination(
                for: URL.self,
                action: { urls, _ in model.handleDrop(urls) },
                isTargeted: { isDropTargeted = $0 }
            )
        }
    }

    // MARK: - 内容

    private var emptyState: some View {
        VStack(spacing: 12) {
            Image(systemName: "photo.on.rectangle.angled")
                .font(.system(size: 46, weight: .regular))
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            Text("将图片拖到这里")
                .font(.title2.weight(.semibold))
            Text("也可以用“打开…”选择一张图片")
                .font(.callout)
                .foregroundStyle(.secondary)
            Button("打开…") {
                model.requestOpenImage()
            }
            .controlSize(.large)
            .disabled(!model.canOpen)
        }
        .padding(32)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func zoomableImage(_ image: CGImage, viewport: CGSize) -> some View {
        let scale = model.viewScale(in: viewport)
        let imageSize = CGSize(
            width: max(1, CGFloat(image.width) * scale),
            height: max(1, CGFloat(image.height) * scale)
        )
        let contentSize = CGSize(
            width: max(viewport.width, imageSize.width + 2 * Self.margin),
            height: max(viewport.height, imageSize.height + 2 * Self.margin)
        )
        let imageRect = CGRect(origin: .zero, size: imageSize)
        let interpolation: Image.Interpolation = scale > model.actualSizeScale * 1.01 ? .none : .high

        return ScrollViewReader { proxy in
            ScrollView([.horizontal, .vertical]) {
                ZStack {
                    Color.clear
                        .frame(width: contentSize.width, height: contentSize.height)
                    ZStack {
                        Image(decorative: image, scale: 1)
                            .resizable()
                            .interpolation(interpolation)
                            .frame(width: imageSize.width, height: imageSize.height)
                        if model.mode == .crop && !model.busy {
                            CropOverlay(
                                imageRect: imageRect,
                                cropNorm: $model.cropNorm,
                                aspect: model.normalizedCropAspect
                            )
                            .frame(width: imageSize.width, height: imageSize.height)
                            .accessibilityElement(children: .ignore)
                            .accessibilityLabel("裁剪选区")
                            .accessibilityValue(cropAccessibilityValue)
                            .accessibilityHint("可在右侧检查器输入位置和尺寸来精确调整")
                        }
                    }
                    .frame(width: imageSize.width, height: imageSize.height)
                    Color.clear
                        .frame(width: 1, height: 1)
                        .id("canvas-center")
                }
                .frame(width: contentSize.width, height: contentSize.height)
            }
            .frame(width: viewport.width, height: viewport.height)
            .onAppear { center(proxy) }
            .onChange(of: model.viewZoom) { _ in center(proxy) }
            .onChange(of: image.width) { _ in center(proxy) }
            .onChange(of: image.height) { _ in center(proxy) }
            .onChange(of: model.sourceURL) { _ in center(proxy) }
        }
    }

    private var cropAccessibilityValue: String {
        let pixels = model.cropPixelRect
        return "左 \(pixels.x)，上 \(pixels.y)，宽 \(pixels.width)，高 \(pixels.height) 像素"
    }

    private func center(_ proxy: ScrollViewProxy) {
        DispatchQueue.main.async {
            proxy.scrollTo("canvas-center", anchor: .center)
        }
    }

    // MARK: - 浮层

    private var progressOverlay: some View {
        VStack(spacing: 10) {
            ProgressView()
                .controlSize(.large)
            Text(model.operationLabel ?? "正在处理…")
                .font(.callout)
        }
        .padding(.horizontal, 22)
        .padding(.vertical, 16)
        .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 14))
        .overlay {
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(.secondary.opacity(0.2), lineWidth: 1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(model.operationLabel ?? "正在处理图片")
    }

    private var dropOverlay: some View {
        VStack(spacing: 10) {
            Image(systemName: "photo.badge.arrow.down")
                .font(.system(size: 34, weight: .regular))
            Text("松开以打开图片")
                .font(.title3.weight(.semibold))
        }
        .foregroundStyle(.tint)
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.accentColor.opacity(0.08))
        .overlay {
            RoundedRectangle(cornerRadius: 14)
                .strokeBorder(
                    Color.accentColor,
                    style: StrokeStyle(lineWidth: 2.5, dash: [8, 6])
                )
                .padding(10)
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
