package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF

/** 剪裁、旋转与按百分比缩放操作。 */
object ImageOps {

    /**
     * 按百分比缩小图片。
     *
     * 为避免大倍率一步缩小时的走样（锯齿），先按 1/2 步进逐级下采样到
     * 目标尺寸的两倍以内，每级都启用双线性滤波，最后再缩放到精确目标尺寸。
     * 内容不变，只改变像素尺寸（例如 2048px → 1024px）。
     */
    fun scaleByPercent(src: Bitmap, percent: Int): Bitmap {
        require(percent in 1..100) { "比例需在 1~100 之间" }
        val targetW = ImageMath.targetSize(src.width, percent)
        val targetH = ImageMath.targetSize(src.height, percent)
        if (targetW == src.width && targetH == src.height) return src

        var cur = src
        while (cur.width / 2 >= targetW && cur.height / 2 >= targetH) {
            val next = Bitmap.createScaledBitmap(cur, cur.width / 2, cur.height / 2, true)
            if (next !== cur && cur !== src) cur.recycle()
            cur = next
        }
        if (cur.width != targetW || cur.height != targetH) {
            val next = Bitmap.createScaledBitmap(cur, targetW, targetH, true)
            if (next !== cur && cur !== src) cur.recycle()
            cur = next
        }
        return cur
    }

    /**
     * 按归一化 [0,1] 矩形剪裁位图。
     * 指定 [aspectRatio] 时吸附到居中的最大精确整数像素比例矩形；默认 FREE 保持旧行为。
     * 若最终选框已覆盖全图则原样返回，不 recycle 源图。
     */
    fun crop(
        src: Bitmap,
        norm: RectF,
        aspectRatio: CropAspectRatio = CropAspectRatio.FREE,
    ): Bitmap {
        val selection = CropMath.pixelSelection(
            CropRect(norm.left, norm.top, norm.right, norm.bottom),
            src.width,
            src.height,
        )
        val fitted = CropMath.constrainedRect(aspectRatio, src.width, src.height, selection)
        if (fitted.left == 0 && fitted.top == 0 &&
            fitted.width == src.width && fitted.height == src.height
        ) {
            return src
        }
        return Bitmap.createBitmap(src, fitted.left, fitted.top, fitted.width, fitted.height)
    }

    /**
     * 立即向左（逆时针 90°）或向右（顺时针 90°）旋转。
     * 源图始终保留，由调用方在替换工作图后决定是否回收。
     */
    fun rotate(src: Bitmap, clockwise: Boolean): Bitmap =
        rotateByDegrees(src, if (clockwise) 90 else 270)

    private fun rotateByDegrees(src: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return src
        val matrix = Matrix().apply { setRotate(normalized.toFloat()) }
        // createBitmap 自动处理 90° / 270° 的宽高交换；不要 recycle src。
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, false)
    }
}
