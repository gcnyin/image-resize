import XCTest
@testable import ImageResize

final class ImageResizeTests: XCTestCase {
    // ---------------------------------------------------------------- 工具

    /// 合成一张带渐变与条纹的小图（有足够的信息量让 JPEG 质量二分有意义）。
    private func makeImage(width: Int, height: Int) -> CGImage {
        let space = CGColorSpace(name: CGColorSpace.sRGB)!
        let ctx = CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
            space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        for y in 0..<height {
            for x in 0..<width {
                let t = Double(x + y) / Double(width + height)
                let stripe = (x + y) % 16 < 8 ? 0.15 : 0.0
                ctx.setFillColor(
                    red: CGFloat(t), green: CGFloat(stripe + t * 0.5), blue: CGFloat(1 - t * 0.7), alpha: 1
                )
                ctx.fill(CGRect(x: x, y: y, width: 1, height: 1))
            }
        }
        return ctx.makeImage()!
    }

    private func makeSolidImage(width: Int, height: Int, red: CGFloat, green: CGFloat, blue: CGFloat) -> CGImage {
        let ctx = CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        ctx.setFillColor(red: red, green: green, blue: blue, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
        return ctx.makeImage()!
    }

    private func tempFile(name: String) -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("imgresize-\(name)")
        try? FileManager.default.removeItem(at: url)
        return url
    }

    private func writePNG(_ image: CGImage, to url: URL) {
        let dest = CGImageDestinationCreateWithURL(url as CFURL, "public.png" as CFString, 1, nil)!
        CGImageDestinationAddImage(dest, image, nil)
        XCTAssertTrue(CGImageDestinationFinalize(dest))
    }

    // ---------------------------------------------------------------- Panels

    func testDefaultExportNameUsesOnlySourceFilename() {
        XCTAssertEqual(Panels.defaultExportName(sourcePath: "/tmp/原图.v2/风景 01.png"), "风景 01-edit")
        XCTAssertEqual(Panels.defaultExportName(sourcePath: "photos/IMG.2026.webp"), "IMG.2026-edit")
        XCTAssertEqual(Panels.defaultExportName(sourcePath: "photos/IMG"), "IMG-edit")
        XCTAssertEqual(Panels.defaultExportName(sourcePath: nil), "image-edit")
    }

    // ---------------------------------------------------------------- ImageFormat

    func testSniffMagicNumbers() {
        XCTAssertEqual(ImageFormat.sniff([0xFF, 0xD8, 0xFF, 0xE0]), .jpeg)
        XCTAssertEqual(ImageFormat.sniff([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0]), .png)
        XCTAssertEqual(
            ImageFormat.sniff([0x52, 0x49, 0x46, 0x46, 0, 0, 0, 0, 0x57, 0x45, 0x42, 0x50]),
            .webp
        )
        // ftyp 盒：brand heic → HEIF；brand mp42 → 未知
        XCTAssertEqual(
            ImageFormat.sniff(Array("    ftypheic....".utf8)),
            .heif
        )
        XCTAssertEqual(
            ImageFormat.sniff(Array("    ftypmp42 ....".utf8)),
            .unknown
        )
        XCTAssertEqual(ImageFormat.sniff([1, 2, 3]), .unknown)
        XCTAssertEqual(ImageFormat.sniff([]), .unknown)
    }

    func testWebpLosslessDetection() {
        // 按 RIFF 结构合成的 WebP：chunk = 四字符码 + 小端长度 + 载荷（奇数长度补 1 字节对齐）
        func chunk(_ fourcc: String, _ payload: [UInt8]) -> [UInt8] {
            let size = UInt32(payload.count)
            var out = Array(fourcc.utf8)
            out += [
                UInt8(size & 0xFF), UInt8((size >> 8) & 0xFF),
                UInt8((size >> 16) & 0xFF), UInt8((size >> 24) & 0xFF),
            ]
            out += payload
            if payload.count % 2 == 1 { out.append(0) }
            return out
        }
        func webp(_ chunks: [(String, [UInt8])]) -> [UInt8] {
            var body: [UInt8] = []
            for (fourcc, payload) in chunks { body += chunk(fourcc, payload) }
            let riffSize = UInt32(body.count + 4)
            var out = Array("RIFF".utf8)
            out += [
                UInt8(riffSize & 0xFF), UInt8((riffSize >> 8) & 0xFF),
                UInt8((riffSize >> 16) & 0xFF), UInt8((riffSize >> 24) & 0xFF),
            ]
            out += Array("WEBP".utf8)
            return out + body
        }
        func lossless(_ bytes: [UInt8]) -> Bool {
            let url = tempFile(name: "detect-\(UUID().uuidString).webp")
            try? Data(bytes).write(to: url)
            defer { try? FileManager.default.removeItem(at: url) }
            return ImageFormat.isWebpLossless(path: url.path)
        }
        func frame(_ inner: String) -> [UInt8] {
            [UInt8](repeating: 0, count: 16) + chunk(inner, [0, 1, 2, 3])
        }

        XCTAssertTrue(lossless(webp([("VP8L", [UInt8](repeating: 0x2F, count: 8))])))
        XCTAssertFalse(lossless(webp([("VP8 ", [UInt8](repeating: 0x30, count: 8))])))
        // ICCP / EXIF 长度不固定（这里 ICCP 还是奇数长度），VP8L 被推离偏移 12 / 30
        XCTAssertTrue(lossless(webp([
            ("VP8X", [UInt8](repeating: 0, count: 10)),
            ("ICCP", [UInt8](repeating: 0x11, count: 5)),
            ("EXIF", [1, 2, 3, 4]),
            ("VP8L", [UInt8](repeating: 0x2F, count: 6)),
        ])))
        // 动图：看 ANMF 帧内首个数据块
        XCTAssertTrue(lossless(webp([
            ("VP8X", [UInt8](repeating: 0, count: 10)),
            ("ANIM", [UInt8](repeating: 0, count: 6)),
            ("ANMF", frame("VP8L")),
        ])))
        XCTAssertFalse(lossless(webp([
            ("VP8X", [UInt8](repeating: 0, count: 10)),
            ("ANIM", [UInt8](repeating: 0, count: 6)),
            ("ANMF", frame("VP8 ")),
        ])))
        // 非 WebP / 空 / 截断：不崩，按有损处理
        XCTAssertFalse(lossless([0xFF, 0xD8, 0xFF, 0xE0]))
        XCTAssertFalse(lossless([]))
        XCTAssertFalse(lossless(Array(webp([("VP8 ", [0, 1, 2, 3])]).prefix(16))))
    }

    // ---------------------------------------------------------------- ImageMath

    func testTargetSize() {
        // .5 靠偶数（与 .NET MathF.Round 一致）：2.5→2、3.5→4
        XCTAssertEqual(ImageMath.targetSize(5, 50), 2)
        XCTAssertEqual(ImageMath.targetSize(7, 50), 4)
        XCTAssertEqual(ImageMath.targetSize(1000, 33), 330)
        XCTAssertEqual(ImageMath.targetSize(1000, 10), 100)
        XCTAssertEqual(ImageMath.targetSize(1, 1), 1)
        XCTAssertEqual(ImageMath.targetSize(99, 200), 198)
    }

    func testSolveQuality() {
        // 单调递增：字节 = 质量 × 10 + 50（encode(97) = 1020）
        let encode = { Int64($0 * 10 + 50) }
        // 全部达标 → max
        XCTAssertEqual(ImageMath.solveQuality(encode: encode, targetBytes: 2000, minQuality: 40, maxQuality: 97), 97)
        // 全部超目标 → min
        XCTAssertEqual(ImageMath.solveQuality(encode: encode, targetBytes: 100, minQuality: 40, maxQuality: 97), 40)
        // 边界：质量 55 产出 600 ≤ 600，56 产出 610 > 600
        XCTAssertEqual(ImageMath.solveQuality(encode: encode, targetBytes: 600, minQuality: 40, maxQuality: 97), 55)
    }

    func testCropAspectRatioCenteredSelectionUsesExactPixels() {
        XCTAssertEqual(CropAspectRatio.free.centeredNorm(imageWidth: 1920, imageHeight: 1080), CGRect(x: 0, y: 0, width: 1, height: 1))
        XCTAssertEqual(CropAspectRatio.original.centeredNorm(imageWidth: 1920, imageHeight: 1080), CGRect(x: 0, y: 0, width: 1, height: 1))
        XCTAssertEqual(CropAspectRatio.sixteenNine.centeredNorm(imageWidth: 1920, imageHeight: 1080), CGRect(x: 0, y: 0, width: 1, height: 1))
        XCTAssertNil(CropAspectRatio.free.normalizedAspect(imageWidth: 1920, imageHeight: 1080))
        XCTAssertEqual(CropAspectRatio.original.normalizedAspect(imageWidth: 1920, imageHeight: 1080), 1)
        XCTAssertEqual(
            Double(CropAspectRatio.fourThree.normalizedAspect(imageWidth: 1920, imageHeight: 1080)!),
            0.75,
            accuracy: 0.000001
        )

        let fourThree = CropAspectRatio.fourThree.centeredNorm(imageWidth: 1920, imageHeight: 1080)
        XCTAssertEqual(fourThree.width, 0.75, accuracy: 0.000001)
        XCTAssertEqual(fourThree.height, 1)
        XCTAssertEqual(fourThree.midX, 0.5, accuracy: 0.000001)

        let portrait = CropAspectRatio.nineSixteen.centeredNorm(imageWidth: 1920, imageHeight: 1080)
        XCTAssertEqual(portrait.width * 1920, 603, accuracy: 0.000001)
        XCTAssertEqual(portrait.height * 1080, 1072, accuracy: 0.000001)
        XCTAssertEqual(portrait.midX, 0.5, accuracy: 0.000001)
        XCTAssertEqual(portrait.midY, 0.5, accuracy: 0.000001)
    }

    func testCropMathKeepsAspectAndAnchor() {
        let anchor = CGPoint(x: 1, y: 1)
        let rect = CropMath.constrainedRect(
            CGRect(x: 0.1, y: 0.6, width: 0.8, height: 0.4),
            aspect: 1,
            anchor: anchor
        )
        XCTAssertEqual(rect.width, 0.4, accuracy: 0.000001)
        XCTAssertEqual(rect.height, 0.4, accuracy: 0.000001)
        XCTAssertEqual(rect.maxX, 1, accuracy: 0.000001)
        XCTAssertEqual(rect.maxY, 1, accuracy: 0.000001)
    }

    // ---------------------------------------------------------------- ImageOps

    func testScaleByPercentSizes() {
        let image = makeImage(width: 100, height: 60)
        XCTAssertEqual(ImageOps.scaleByPercent(image, 50).width, 50)
        XCTAssertEqual(ImageOps.scaleByPercent(image, 50).height, 30)
        XCTAssertEqual(ImageOps.scaleByPercent(image, 10).width, 10)
        // 100% 原样返回
        XCTAssertTrue(ImageOps.scaleByPercent(image, 100) === image)
    }

    func testCropNormalized() {
        let image = makeImage(width: 100, height: 60)
        let left = ImageOps.crop(image, CGRect(x: 0, y: 0, width: 0.5, height: 1))
        XCTAssertEqual(left.width, 50)
        XCTAssertEqual(left.height, 60)
        let center = ImageOps.crop(image, CGRect(x: 0.25, y: 0.25, width: 0.5, height: 0.5))
        XCTAssertEqual(center.width, 50)
        XCTAssertEqual(center.height, 30)
        // 全图原样返回
        XCTAssertTrue(ImageOps.crop(image, CGRect(x: 0, y: 0, width: 1, height: 1)) === image)
    }

    func testCropWithAspectRatioSnapsToExactPixels() throws {
        let image = makeImage(width: 100, height: 60)
        let sixteenNine = ImageOps.crop(
            image,
            CGRect(x: 0, y: 0, width: 1, height: 1),
            aspectRatio: .sixteenNine
        )
        XCTAssertEqual(sixteenNine.width, 96)
        XCTAssertEqual(sixteenNine.height, 54)

        let square = ImageOps.crop(
            image,
            CGRect(x: 0, y: 0, width: 1, height: 1),
            aspectRatio: .square
        )
        XCTAssertEqual(square.width, 60)
        XCTAssertEqual(square.height, 60)

        // 精确比例裁剪仍保持像素内容（取原图中心 1×1 与结果中心 1×1 比对）。
        let sourcePixel = try ImageEncoder.pixelData(of: ImageOps.crop(image, CGRect(x: 0.5, y: 0.5, width: 0.01, height: 0.01)))
        let croppedPixel = try ImageEncoder.pixelData(of: ImageOps.crop(sixteenNine, CGRect(x: 0.5, y: 0.5, width: 0.01, height: 0.01)))
        XCTAssertEqual(croppedPixel, sourcePixel)
    }

    func testRotateClockwiseSwapsDimensionsAndPixelOrder() throws {
        let red = makeSolidImage(width: 1, height: 1, red: 1, green: 0, blue: 0)
        let blue = makeSolidImage(width: 1, height: 1, red: 0, green: 0, blue: 1)
        let ctx = CGContext(
            data: nil, width: 2, height: 1, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        ctx.draw(red, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        ctx.draw(blue, in: CGRect(x: 1, y: 0, width: 1, height: 1))
        let source = ctx.makeImage()!

        let rotated = ImageOps.rotate(source, clockwise: true)
        XCTAssertEqual(rotated.width, 1)
        XCTAssertEqual(rotated.height, 2)
        let top = ImageOps.crop(rotated, CGRect(x: 0, y: 0, width: 1, height: 0.5))
        let bottom = ImageOps.crop(rotated, CGRect(x: 0, y: 0.5, width: 1, height: 0.5))
        XCTAssertEqual(try ImageEncoder.pixelData(of: top), try ImageEncoder.pixelData(of: red))
        XCTAssertEqual(try ImageEncoder.pixelData(of: bottom), try ImageEncoder.pixelData(of: blue))

        let restored = ImageOps.rotate(rotated, clockwise: false)
        XCTAssertEqual(restored.width, 2)
        XCTAssertEqual(restored.height, 1)
        XCTAssertEqual(try ImageEncoder.pixelData(of: restored), try ImageEncoder.pixelData(of: source))
    }

    // ---------------------------------------------------------------- ImageLoader

    func testLoadCapsLongestSide() throws {
        let big = makeImage(width: 6000, height: 3000)
        let url = tempFile(name: "big.png")
        writePNG(big, to: url)
        defer { try? FileManager.default.removeItem(at: url) }

        let loaded = try ImageLoader.load(path: url.path)
        XCTAssertEqual(loaded.cgImage.width, ImageLoader.maxWorkDim)
        XCTAssertEqual(loaded.cgImage.height, 2048)
        XCTAssertEqual(loaded.sourceWidth, 6000)
        XCTAssertEqual(loaded.sourceHeight, 3000)
        XCTAssertEqual(loaded.format, .png)
        XCTAssertGreaterThan(loaded.sourceFileBytes, 0)
    }

    func testLoadSmallImageKeepsSize() throws {
        let small = makeImage(width: 320, height: 200)
        let url = tempFile(name: "small.png")
        writePNG(small, to: url)
        defer { try? FileManager.default.removeItem(at: url) }

        let loaded = try ImageLoader.load(path: url.path)
        XCTAssertEqual(loaded.cgImage.width, 320)
        XCTAssertEqual(loaded.cgImage.height, 200)
    }

    // ---------------------------------------------------------------- ImageEncoder

    func testEncodeJpegConstantRate() throws {
        let image = makeImage(width: 512, height: 512)
        let sourceBytes: Int64 = 200_000
        // 缩到 1/2 边长 → 像素 1/4 → 目标字节数 ≈ 50 KB
        let half = ImageOps.scaleByPercent(image, 50)
        let encoded = try ImageEncoder.encode(
            half,
            sourceKind: .jpeg,
            sourceFileBytes: sourceBytes,
            sourcePixels: Int64(image.width) * Int64(image.height),
            sourceWebpLossless: false
        )
        let target = sourceBytes * Int64(half.width) * Int64(half.height)
            / (Int64(image.width) * Int64(image.height))
        XCTAssertEqual(encoded.ext, "jpg")
        XCTAssertLessThanOrEqual(Int64(encoded.data.count), target)
        XCTAssertGreaterThan(encoded.data.count, 0)
    }

    func testEncodePngLosslessRoundtrip() throws {
        let image = makeImage(width: 100, height: 80)
        let encoded = try ImageEncoder.encode(
            image, sourceKind: .png, sourceFileBytes: 50_000,
            sourcePixels: Int64(image.width) * Int64(image.height), sourceWebpLossless: false
        )
        XCTAssertEqual(encoded.ext, "png")
        XCTAssertEqual(encoded.mime, "image/png")

        // PNG 无损：解码逐像素一致
        let source = try ImageEncoder.pixelData(of: image)
        let decoded = CGImageSourceCreateWithData(encoded.data as CFData, nil).flatMap {
            CGImageSourceCreateImageAtIndex($0, 0, nil)
        }
        XCTAssertNotNil(decoded)
        XCTAssertEqual(try ImageEncoder.pixelData(of: decoded!), source)
    }

    func testEncodeHeicKeepsFormat() throws {
        let image = makeImage(width: 256, height: 256)
        let encoded = try ImageEncoder.encode(
            image, sourceKind: .heif, sourceFileBytes: 100_000,
            sourcePixels: Int64(image.width) * Int64(image.height), sourceWebpLossless: false
        )
        XCTAssertEqual(encoded.ext, "heic")
        XCTAssertEqual(encoded.mime, "image/heic")
        let source = CGImageSourceCreateWithData(encoded.data as CFData, nil)
        XCTAssertNotNil(source)
        XCTAssertEqual(CGImageSourceGetCount(source!), 1)
    }

    func testEncodeLosslessWebpPixelFidelity() throws {
        // libwebp 无损编码：输出解码后逐像素一致
        let image = makeImage(width: 96, height: 96)
        let encoded = try ImageEncoder.encode(
            image, sourceKind: .webp, sourceFileBytes: 30_000,
            sourcePixels: Int64(image.width) * Int64(image.height), sourceWebpLossless: true
        )
        XCTAssertEqual(encoded.ext, "webp")
        let decoded = CGImageSourceCreateWithData(encoded.data as CFData, nil).flatMap {
            CGImageSourceCreateImageAtIndex($0, 0, nil)
        }
        XCTAssertNotNil(decoded)
        XCTAssertEqual(try ImageEncoder.pixelData(of: decoded!), try ImageEncoder.pixelData(of: image))
    }

    func testEncodeLossyWebpConstantRate() throws {
        let image = makeImage(width: 512, height: 512)
        let sourceBytes: Int64 = 200_000
        let half = ImageOps.scaleByPercent(image, 50)
        let encoded = try ImageEncoder.encode(
            half, sourceKind: .webp, sourceFileBytes: sourceBytes,
            sourcePixels: Int64(image.width) * Int64(image.height), sourceWebpLossless: false
        )
        XCTAssertEqual(encoded.ext, "webp")
        let target = sourceBytes * Int64(half.width) * Int64(half.height)
            / (Int64(image.width) * Int64(image.height))
        XCTAssertLessThanOrEqual(Int64(encoded.data.count), target)
        XCTAssertGreaterThan(encoded.data.count, 0)
    }

    // ---------------------------------------------------------------- 编辑历史

    func testRotatedCropSelectionFollowsImageOrientation() {
        let rect = CGRect(x: 0.1, y: 0.2, width: 0.3, height: 0.4)
        let clockwise = EditOperation.rotatedNormalizedRect(rect, clockwise: true)
        XCTAssertEqual(clockwise.minX, 0.4, accuracy: 0.0001)
        XCTAssertEqual(clockwise.minY, 0.1, accuracy: 0.0001)
        XCTAssertEqual(clockwise.width, 0.4, accuracy: 0.0001)
        XCTAssertEqual(clockwise.height, 0.3, accuracy: 0.0001)
        let restored = EditOperation.rotatedNormalizedRect(clockwise, clockwise: false)
        XCTAssertEqual(restored.minX, rect.minX, accuracy: 0.0001)
        XCTAssertEqual(restored.minY, rect.minY, accuracy: 0.0001)
        XCTAssertEqual(restored.width, rect.width, accuracy: 0.0001)
        XCTAssertEqual(restored.height, rect.height, accuracy: 0.0001)

        let before = CropSelection(rect: rect, ratio: .fourThree)
        let rotated = EditOperation.rotate(clockwise: true).selection(after: before)
        XCTAssertEqual(rotated.rect, clockwise)
        XCTAssertEqual(rotated.ratio, .threeFour)
        XCTAssertEqual(CropAspectRatio.nineSixteen.rotated(clockwise: true), .sixteenNine)
        XCTAssertEqual(CropAspectRatio.square.rotated(clockwise: true), .square)
    }

    func testResizeKeepsPendingSelectionAndCropResetsIt() {
        let selection = CropSelection(
            rect: CGRect(x: 0.2, y: 0.3, width: 0.4, height: 0.5),
            ratio: .free
        )
        XCTAssertEqual(EditOperation.resize(percent: 50).selection(after: selection), selection)

        let cropped = EditOperation.crop(rect: selection.rect, ratio: .free)
            .selection(after: selection)
        XCTAssertEqual(cropped.rect, CGRect(x: 0, y: 0, width: 1, height: 1))
    }

    func testEditHistoryUndoRedoAndExportBaseline() {
        var history = EditHistory()
        let initial = CropSelection.full
        let crop = EditRecord(
            operation: .crop(rect: CGRect(x: 0.25, y: 0.25, width: 0.5, height: 0.5), ratio: .free),
            selectionBefore: initial,
            selectionAfter: CropSelection(
                rect: CGRect(x: 0, y: 0, width: 1, height: 1),
                ratio: .free
            )
        )

        XCTAssertFalse(history.canUndo)
        XCTAssertFalse(history.canRedo)
        XCTAssertFalse(history.isDirty)

        history.record(crop)
        XCTAssertEqual(history.undoTitle, "裁剪")
        XCTAssertTrue(history.isDirty)

        history.markExported()
        XCTAssertFalse(history.isDirty)

        XCTAssertEqual(history.undo(), crop)
        XCTAssertTrue(history.isDirty)
        XCTAssertEqual(history.redoTitle, "裁剪")

        XCTAssertEqual(history.redo(), crop)
        XCTAssertFalse(history.isDirty)
        XCTAssertFalse(history.canRedo)

        XCTAssertEqual(history.undo(), crop)
        let resize = EditRecord(
            operation: .resize(percent: 50),
            selectionBefore: crop.selectionBefore,
            selectionAfter: crop.selectionBefore
        )
        history.record(resize)
        XCTAssertFalse(history.canRedo)
        XCTAssertEqual(history.operations, [.resize(percent: 50)])
        XCTAssertEqual(history.undoTitle, "缩放")
        XCTAssertTrue(history.isDirty)
    }

    @MainActor
    func testEditorModelApplyUndoRedoAndDirtyState() async throws {
        _ = NSApplication.shared
        let url = tempFile(name: "model-flow.png")
        writePNG(makeImage(width: 120, height: 80), to: url)
        defer { try? FileManager.default.removeItem(at: url) }

        let model = EditorModel()
        model.start(with: url.path)
        try await waitUntil { model.source != nil && !model.busy }
        XCTAssertFalse(model.hasUnexportedChanges)
        XCTAssertFalse(model.canUndo)

        model.setCropPixelRect(CropPixelRect(x: 10, y: 10, width: 80, height: 40))
        model.applyCrop()
        try await waitUntil { !model.busy && model.history.canUndo }
        XCTAssertEqual(model.current?.width, 80)
        XCTAssertEqual(model.current?.height, 40)
        XCTAssertTrue(model.hasUnexportedChanges)
        XCTAssertEqual(model.history.undoTitle, "裁剪")

        model.undo()
        try await waitUntil { !model.busy && model.current?.width == 120 }
        XCTAssertEqual(model.current?.height, 80)
        XCTAssertFalse(model.hasUnexportedChanges)
        XCTAssertEqual(model.history.redoTitle, "裁剪")

        model.redo()
        try await waitUntil { !model.busy && model.current?.width == 80 }
        XCTAssertEqual(model.current?.height, 40)
        XCTAssertTrue(model.hasUnexportedChanges)

        model.setPercent(50)
        model.applyResize()
        try await waitUntil { !model.busy && model.current?.width == 40 }
        XCTAssertEqual(model.current?.height, 20)
        XCTAssertEqual(model.history.undoTitle, "缩放")

        model.undo()
        try await waitUntil { !model.busy && model.current?.width == 80 }
        XCTAssertEqual(model.current?.height, 40)
        XCTAssertTrue(model.canRedo)
    }

    @MainActor
    private func waitUntil(
        timeout: TimeInterval = 3,
        predicate: @escaping () -> Bool
    ) async throws {
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if predicate() { return }
            try await Task.sleep(nanoseconds: 10_000_000)
        }
        XCTFail("等待异步编辑状态超时")
        throw TimeoutError()
    }

    private struct TimeoutError: Error {}
}
