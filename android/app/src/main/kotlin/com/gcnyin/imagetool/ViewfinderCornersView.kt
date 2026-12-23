package com.gcnyin.imagetool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/** 空态示例拼贴外的四个直角取景角标。 */
class ViewfinderCornersView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val cornerLength = 21f * density
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.empty_accent)
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.MITER
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val inset = paint.strokeWidth / 2f
        val left = inset
        val top = inset
        val right = width - inset
        val bottom = height - inset
        val length = cornerLength.coerceAtMost(minOf(width, height) / 2f)

        drawCorner(canvas, left + length, top, left, top, left, top + length)
        drawCorner(canvas, right - length, top, right, top, right, top + length)
        drawCorner(canvas, left + length, bottom, left, bottom, left, bottom - length)
        drawCorner(canvas, right - length, bottom, right, bottom, right, bottom - length)
    }

    private fun drawCorner(
        canvas: Canvas,
        startX: Float,
        startY: Float,
        cornerX: Float,
        cornerY: Float,
        endX: Float,
        endY: Float,
    ) {
        path.reset()
        path.moveTo(startX, startY)
        path.lineTo(cornerX, cornerY)
        path.lineTo(endX, endY)
        canvas.drawPath(path, paint)
    }
}
