package com.gcnyin.imagetool

import kotlin.math.abs
import kotlin.math.roundToInt

/** 剪裁比例；ORIGINAL 始终指向当前工作图的宽高比。 */
enum class CropAspectRatio(val unitWidth: Int, val unitHeight: Int) {
    FREE(0, 0),
    ORIGINAL(0, 0),
    SQUARE(1, 1),
    RATIO_4_3(4, 3),
    RATIO_3_4(3, 4),
    RATIO_16_9(16, 9),
    RATIO_9_16(9, 16),
    ;

    /** 最简宽高单位；自由比例返回 null，原图比例按当前尺寸约分。 */
    fun ratioUnits(imageWidth: Int, imageHeight: Int): Pair<Int, Int>? = when (this) {
        FREE -> null
        ORIGINAL -> CropMath.simplifyRatio(imageWidth, imageHeight)
        else -> unitWidth to unitHeight
    }
}

/** 归一化坐标点，两个分量均位于 [0,1]。 */
data class CropPoint(val x: Float, val y: Float)

/** 归一化选区，坐标相对于当前工作图。 */
data class CropRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/** 整数像素选区，右 / 下边界为开边界。 */
data class PixelCropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** 纯 Kotlin 剪裁数学，不依赖 Android 类，便于 JVM 单测。 */
object CropMath {

    /** 用 gcd 约分宽高比，例如 1920×1080 → 16:9。 */
    fun simplifyRatio(width: Int, height: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "宽高必须为正数" }
        val divisor = gcd(width, height)
        return width / divisor to height / divisor
    }

    /**
     * 比例选区的居中最大精确整数像素矩形，再转换为归一化坐标。
     * 这样覆盖层显示的选区与实际剪裁输出一致；原图比例和自由比例自然全图。
     */
    fun centeredNorm(
        ratio: CropAspectRatio,
        imageWidth: Int,
        imageHeight: Int,
    ): CropRect {
        require(imageWidth > 0 && imageHeight > 0) { "图片尺寸必须为正数" }
        val full = PixelCropRect(0, 0, imageWidth, imageHeight)
        val fitted = constrainedRect(ratio, imageWidth, imageHeight, full)
        return CropRect(
            left = fitted.left.toFloat() / imageWidth,
            top = fitted.top.toFloat() / imageHeight,
            right = fitted.right.toFloat() / imageWidth,
            bottom = fitted.bottom.toFloat() / imageHeight,
        )
    }

    /** 把归一化选区转换为整数像素选区，保持旧版 ImageOps.crop 的取整规则。 */
    fun pixelSelection(
        norm: CropRect,
        imageWidth: Int,
        imageHeight: Int,
    ): PixelCropRect {
        require(imageWidth > 0 && imageHeight > 0) { "图片尺寸必须为正数" }
        val left = (norm.left * imageWidth).roundToInt().coerceIn(0, imageWidth - 1)
        val top = (norm.top * imageHeight).roundToInt().coerceIn(0, imageHeight - 1)
        val width = (norm.width * imageWidth).roundToInt().coerceIn(1, imageWidth - left)
        val height = (norm.height * imageHeight).roundToInt().coerceIn(1, imageHeight - top)
        return PixelCropRect(left, top, left + width, top + height)
    }

    /**
     * 在整数像素选区内吸附出居中的最大精确比例矩形。
     *
     * 先约分为最简单位，再令 scale=min(reqW/unitW, reqH/unitH)，向下取整后
     * 同时乘以宽高单位，避免分别四舍五入造成 16:9 等比例漂移。比例矩形
     * 小于一个单位时无法表示，回退到原选区。
     */
    fun constrainedRect(
        ratio: CropAspectRatio,
        imageWidth: Int,
        imageHeight: Int,
        selection: PixelCropRect,
    ): PixelCropRect {
        require(imageWidth > 0 && imageHeight > 0) { "图片尺寸必须为正数" }
        require(selection.width > 0 && selection.height > 0) { "选区尺寸必须为正数" }
        val units = ratio.ratioUnits(imageWidth, imageHeight) ?: return selection
        val (unitWidth, unitHeight) = units
        val scale = minOf(
            selection.width.toDouble() / unitWidth,
            selection.height.toDouble() / unitHeight,
        )
        if (scale < 1.0) return selection

        val wholeUnits = scale.toInt()
        val width = wholeUnits * unitWidth
        val height = wholeUnits * unitHeight
        val left = selection.left + (selection.width - width) / 2
        val top = selection.top + (selection.height - height) / 2
        return PixelCropRect(left, top, left + width, top + height)
    }

    /**
     * 以固定角 [anchor] 为基准，朝 [moving] 的方向生成保持比例的最大选区。
     * 坐标使用归一化宽高，因此 [normalizedAspect] 必须是“归一化宽 / 归一化高”，
     * 即目标像素宽高比乘以 imageHeight / imageWidth。
     */
    fun resizeFromAnchor(
        anchor: CropPoint,
        moving: CropPoint,
        normalizedAspect: Float,
        minWidth: Float = 0f,
        minHeight: Float = 0f,
    ): CropRect {
        require(normalizedAspect > 0f && normalizedAspect.isFinite()) { "比例必须为正数" }
        val anchorX = anchor.x.coerceIn(0f, 1f)
        val anchorY = anchor.y.coerceIn(0f, 1f)
        val dx = moving.x - anchorX
        val dy = moving.y - anchorY
        val boundaryWidth = if (dx < 0f) anchorX else 1f - anchorX
        val boundaryHeight = if (dy < 0f) anchorY else 1f - anchorY
        // 最小尺寸只能把选区撑到图片边界，不能越过边界。
        val maxRatioWidth = minOf(boundaryWidth, boundaryHeight * normalizedAspect)
        val requiredWidth = maxOf(minWidth.coerceAtLeast(0f), minHeight.coerceAtLeast(0f) * normalizedAspect)
        var width = minOf(abs(dx), abs(dy) * normalizedAspect, maxRatioWidth)
        if (width < requiredWidth) width = minOf(requiredWidth, maxRatioWidth)
        val height = width / normalizedAspect
        val left = if (dx < 0f) anchorX - width else anchorX
        val top = if (dy < 0f) anchorY - height else anchorY
        return CropRect(left, top, left + width, top + height)
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = a
        var y = b
        while (y != 0) {
            val remainder = x % y
            x = y
            y = remainder
        }
        return x
    }
}
