package com.gcnyin.imagetool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * 主照片显示容器：真实照片始终直角显示（cornerRadiusPx 保持 0），
 * 不对用户照片做圆角裁切，保证预览与输出像素图一致。
 * 空态示例图的圆角由 [RoundedImageView] 单独持有，不影响用户照片。
 */
class PhotoFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    var cornerRadiusPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
                invalidateOutline()
            }
        }

    private val clipPath = Path()

    override fun draw(canvas: Canvas) {
        if (cornerRadiusPx <= 0f || width <= 0 || height <= 0) {
            super.draw(canvas)
            return
        }
        val save = canvas.save()
        clipPath.reset()
        clipPath.addRoundRect(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            cornerRadiusPx,
            cornerRadiusPx,
            Path.Direction.CW,
        )
        canvas.clipPath(clipPath)
        super.draw(canvas)
        canvas.restoreToCount(save)
    }
}
