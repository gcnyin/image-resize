package com.gcnyin.imagetool

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.core.graphics.drawable.DrawableCompat
import kotlin.math.roundToInt

/**
 * 工作台模式 tab：把图标与文字作为一组整体居中。
 * 原生 RadioButton 的 drawableStart 会贴在控件左缘、文字单独居中，选中白块里会显得割裂。
 */
class IconTabRadioButton @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.radioButtonStyle,
) : AppCompatRadioButton(context, attrs, defStyleAttr) {

    private var tabLabel: String = ""
    private var tabIcon: Drawable? = null
    private var iconGapPx: Float = 0f
    private var contentColors: ColorStateList? = null

    override fun onFinishInflate() {
        super.onFinishInflate()
        tabLabel = text?.toString().orEmpty()
        tabIcon = compoundDrawablesRelative.firstOrNull { it != null }?.mutate()
        iconGapPx = compoundDrawablePadding.toFloat()
        contentColors = textColors
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null)
        text = ""
        if (contentDescription.isNullOrEmpty()) contentDescription = tabLabel
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val icon = tabIcon
        val label = tabLabel
        val color = contentColors?.getColorForState(drawableState, currentTextColor)
            ?: currentTextColor
        val textWidth = paint.measureText(label)
        val iconWidth = icon?.intrinsicWidth ?: 0
        val iconHeight = icon?.intrinsicHeight ?: 0
        val gap = if (iconWidth > 0 && textWidth > 0f) iconGapPx else 0f
        val startX = (width - (iconWidth + gap + textWidth)) / 2f

        if (icon != null) {
            DrawableCompat.setTint(icon, color)
            val left = startX.roundToInt()
            val top = ((height - iconHeight) / 2f).roundToInt()
            icon.setBounds(left, top, left + iconWidth, top + iconHeight)
            icon.draw(canvas)
        }
        if (label.isNotEmpty()) {
            paint.color = color
            val baseline = height / 2f - (paint.ascent() + paint.descent()) / 2f
            canvas.drawText(label, startX + iconWidth + gap, baseline, paint)
        }
    }
}
