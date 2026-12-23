package com.gcnyin.imagetool

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.annotation.DrawableRes

/** 空态背景的低成本平铺纹理；只解码一次并交给 Shader 平铺。 */
class TiledTextureDrawable(
    context: Context,
    @DrawableRes textureRes: Int,
    tileDp: Float,
    alpha: Int,
) : Drawable() {

    private val bitmap = BitmapFactory.decodeResource(context.resources, textureRes)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also { shader ->
            val density = context.resources.displayMetrics.density
            val scale = density * tileDp / bitmap.width.coerceAtLeast(1)
            shader.setLocalMatrix(Matrix().apply { setScale(scale, scale) })
        }
        this.alpha = alpha
    }

    override fun draw(canvas: Canvas) {
        if (!bounds.isEmpty) canvas.drawRect(bounds, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
