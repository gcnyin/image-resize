package com.gcnyin.imagetool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatImageView

/** 空态示例图使用的圆角 ImageView；只作用于示例素材，不参与用户照片裁切。 */
class RoundedImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AppCompatImageView(context, attrs, defStyleAttr) {

    var cornerRadiusPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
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
