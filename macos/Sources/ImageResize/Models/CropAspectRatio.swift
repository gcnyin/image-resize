import CoreGraphics
import Foundation

/// 剪裁比例。除“自由”外，选区在拖动时保持比例；应用剪裁时再吸附到精确整数像素。
enum CropAspectRatio: String, CaseIterable, Identifiable, Equatable {
    case free
    case original
    case square
    case fourThree
    case threeFour
    case sixteenNine
    case nineSixteen

    var id: String { rawValue }

    /// 图片旋转 90° 后，横纵比互换；方形和自由比例保持不变。
    func rotated(clockwise: Bool) -> CropAspectRatio {
        switch self {
        case .fourThree: return .threeFour
        case .threeFour: return .fourThree
        case .sixteenNine: return .nineSixteen
        case .nineSixteen: return .sixteenNine
        case .free, .original, .square: return self
        }
    }

    var title: String {
        switch self {
        case .free: return "自由"
        case .original: return "原图"
        case .square: return "1:1"
        case .fourThree: return "4:3"
        case .threeFour: return "3:4"
        case .sixteenNine: return "16:9"
        case .nineSixteen: return "9:16"
        }
    }

    /// 当前工作图尺寸下，目标比例的像素尺寸；自由比例返回 nil。
    func pixelSize(imageWidth: Int, imageHeight: Int) -> (width: Int, height: Int)? {
        switch self {
        case .free:
            return nil
        case .original:
            return (imageWidth, imageHeight)
        case .square:
            return (1, 1)
        case .fourThree:
            return (4, 3)
        case .threeFour:
            return (3, 4)
        case .sixteenNine:
            return (16, 9)
        case .nineSixteen:
            return (9, 16)
        }
    }

    /// 归一化选区的宽/高比例。显示区域与位图等比例，因此可直接用于覆盖层约束。
    func normalizedAspect(imageWidth: Int, imageHeight: Int) -> CGFloat? {
        guard let size = pixelSize(imageWidth: imageWidth, imageHeight: imageHeight),
              size.width > 0, size.height > 0, imageWidth > 0, imageHeight > 0 else { return nil }
        return CGFloat(size.width) * CGFloat(imageHeight)
            / (CGFloat(size.height) * CGFloat(imageWidth))
    }

    /// 居中的最大选区。固定比例先约成最简整数单位，保证结果宽高严格符合比例。
    func centeredNorm(imageWidth: Int, imageHeight: Int) -> CGRect {
        guard let size = pixelSize(imageWidth: imageWidth, imageHeight: imageHeight),
              size.width > 0, size.height > 0, imageWidth > 0, imageHeight > 0 else {
            return CGRect(x: 0, y: 0, width: 1, height: 1)
        }
        let unit = CropMath.gcd(size.width, size.height)
        let unitWidth = size.width / unit
        let unitHeight = size.height / unit
        let scale = min(imageWidth / unitWidth, imageHeight / unitHeight)
        if scale >= 1 {
            let width = unitWidth * scale
            let height = unitHeight * scale
            return CGRect(
                x: Double(imageWidth - width) / (2 * Double(imageWidth)),
                y: Double(imageHeight - height) / (2 * Double(imageHeight)),
                width: Double(width) / Double(imageWidth),
                height: Double(height) / Double(imageHeight)
            )
        }

        // 极小图（比例单位本身放不下）退回归一化最大选区；应用剪裁时同样会回退。
        let aspect = CGFloat(size.width) / CGFloat(size.height)
        let imageAspect = CGFloat(imageWidth) / CGFloat(imageHeight)
        let width: CGFloat
        let height: CGFloat
        if imageAspect > aspect {
            height = 1
            width = aspect / imageAspect
        } else {
            width = 1
            height = imageAspect / aspect
        }
        return CGRect(
            x: (1 - width) / 2,
            y: (1 - height) / 2,
            width: width,
            height: height
        )
    }
}

/// 与平台无关的选框约束数学。
enum CropMath {
    static func gcd(_ a: Int, _ b: Int) -> Int {
        var x = abs(a)
        var y = abs(b)
        while y != 0 {
            let r = x % y
            x = y
            y = r
        }
        return max(x, 1)
    }

    /// 以 [anchor] 为固定角，把提议选区调整为指定归一化宽高比，并限制在 [0,1] 内。
    static func constrainedRect(_ proposed: CGRect, aspect: CGFloat, anchor: CGPoint) -> CGRect {
        guard aspect.isFinite, aspect > 0 else { return proposed }
        let goesRight = anchor.x <= proposed.midX
        let goesDown = anchor.y <= proposed.midY
        let maxWidth = goesRight ? 1 - anchor.x : anchor.x
        let maxHeight = goesDown ? 1 - anchor.y : anchor.y

        var width = max(0, proposed.width)
        var height = max(0, proposed.height)
        if width > height * aspect {
            width = height * aspect
        } else {
            height = width / aspect
        }
        if width > maxWidth {
            width = maxWidth
            height = width / aspect
        }
        if height > maxHeight {
            height = maxHeight
            width = height * aspect
        }

        let x = goesRight ? anchor.x : anchor.x - width
        let y = goesDown ? anchor.y : anchor.y - height
        return CGRect(x: x, y: y, width: width, height: height)
    }
}
