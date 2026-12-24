import CoreGraphics

/// 缩放与按百分比缩小操作。
enum ImageOps {
    /// 逐级缩放用中等插值（≈线性），最后精确到目标尺寸用高质量插值。
    ///
    /// 按百分比缩小图片。为避免一次缩小带来的锯齿，先按 1/2 逐级下采样；
    /// 目标尺寸到达后，再做一次高质量插值缩放到精确目标尺寸。
    /// 缩放不变形，只改变边长尺寸。
    static func scaleByPercent(_ src: CGImage, _ percent: Int) -> CGImage {
        guard (1...100).contains(percent) else {
            fatalError("百分比须在 1~100 之间")
        }
        let targetW = ImageMath.targetSize(src.width, percent)
        let targetH = ImageMath.targetSize(src.height, percent)
        if targetW == src.width && targetH == src.height { return src }

        var cur = src
        while cur.width / 2 >= targetW && cur.height / 2 >= targetH {
            cur = scale(cur, cur.width / 2, cur.height / 2, quality: .medium)
        }
        if cur.width != targetW || cur.height != targetH {
            cur = scale(cur, targetW, targetH, quality: .high)
        }
        return cur
    }

    /// 裁剪一个 [0,1] 归一化矩形内的位图。若覆盖全图则原样返回。
    /// 指定 [aspectRatio] 时，会在用户选区内吸附到最大的精确整数像素比例矩形。
    static func crop(
        _ src: CGImage,
        _ norm: CGRect,
        aspectRatio: CropAspectRatio = .free
    ) -> CGImage {
        let rect = cropRect(src, norm, aspectRatio: aspectRatio)
        if rect.width == CGFloat(src.width), rect.height == CGFloat(src.height) { return src }
        return src.cropping(to: rect) ?? src
    }

    /// 检查器预览与实际裁剪共用同一套像素取整规则。
    static func cropRect(_ src: CGImage, _ norm: CGRect, aspectRatio: CropAspectRatio) -> CGRect {
        var x = clamp(Int((norm.minX * CGFloat(src.width)).rounded()), 0, src.width - 1)
        var y = clamp(Int((norm.minY * CGFloat(src.height)).rounded()), 0, src.height - 1)
        var w = clamp(Int((norm.width * CGFloat(src.width)).rounded()), 1, src.width - x)
        var h = clamp(Int((norm.height * CGFloat(src.height)).rounded()), 1, src.height - y)

        if let target = aspectRatio.pixelSize(imageWidth: src.width, imageHeight: src.height) {
            let unit = CropMath.gcd(target.width, target.height)
            let unitWidth = target.width / unit
            let unitHeight = target.height / unit
            let scale = min(w / unitWidth, h / unitHeight)
            if scale >= 1 {
                let exactWidth = unitWidth * scale
                let exactHeight = unitHeight * scale
                x = clamp(x + (w - exactWidth) / 2, 0, src.width - exactWidth)
                y = clamp(y + (h - exactHeight) / 2, 0, src.height - exactHeight)
                w = exactWidth
                h = exactHeight
            }
        }

        return CGRect(x: x, y: y, width: w, height: h)
    }

    /// 顺时针或逆时针旋转 90°。只做像素重排，不插值、不改变像素内容。
    static func rotate(_ src: CGImage, clockwise: Bool) -> CGImage {
        guard let ctx = CGContext(
            data: nil, width: src.height, height: src.width, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpace(name: CGColorSpace.sRGB)!,
            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        ) else {
            fatalError("旋转失败")
        }
        ctx.interpolationQuality = .none
        if clockwise {
            ctx.translateBy(x: 0, y: CGFloat(src.width))
            ctx.rotate(by: -.pi / 2)
        } else {
            ctx.translateBy(x: CGFloat(src.height), y: 0)
            ctx.rotate(by: .pi / 2)
        }
        ctx.draw(src, in: CGRect(x: 0, y: 0, width: src.width, height: src.height))
        guard let rotated = ctx.makeImage() else { fatalError("旋转失败") }
        return rotated
    }

    /// 逐级 1/2 下采样，直到最长边不超过 maxDim。（加载主路径用 ImageIO 缩略图，此函数备用/测试）
    static func downsampleToCap(_ src: CGImage, _ maxDim: Int) -> CGImage {
        var cur = src
        while max(cur.width, cur.height) > maxDim {
            cur = scale(cur, max(1, cur.width / 2), max(1, cur.height / 2), quality: .medium)
        }
        return cur
    }

    private static func scale(_ src: CGImage, _ width: Int, _ height: Int, quality: CGInterpolationQuality) -> CGImage {
        let space = CGColorSpace(name: CGColorSpace.sRGB)!
        let ctx = CGContext(
            data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
            space: space, bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
        )!
        ctx.interpolationQuality = quality
        ctx.draw(src, in: CGRect(x: 0, y: 0, width: width, height: height))
        return ctx.makeImage()!
    }

    private static func clamp(_ value: Int, _ lower: Int, _ upper: Int) -> Int {
        Swift.min(Swift.max(value, lower), upper)
    }
}
