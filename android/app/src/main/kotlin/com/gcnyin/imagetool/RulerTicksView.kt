package com.gcnyin.imagetool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/** 画布两侧的装饰刻度，不参与触控。 */
class RulerTicksView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val step = 16f * density
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.ruler_tick)
        strokeWidth = density
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val half = tickPaint.strokeWidth / 2f
        var y = half
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, tickPaint)
            y += step
        }
    }
}
