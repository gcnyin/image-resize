package com.gcnyin.imagetool

import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import kotlin.math.roundToInt

/**
 * 七个比例格的响应式轨道（外层由布局套 bg_tool_rail 轨道底）：
 * - ≥360dp 屏幕：7 项一行，每项高 40dp；
 * - 320–359dp 屏幕：4 + 3 两行，第二行 3 格按整行均分拉满宽，每项至少 44dp，不再压缩到不可点。
 */
class RatioRailLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ViewGroup(context, attrs) {

    private val density = resources.displayMetrics.density
    private val gapPx = (2f * density).roundToInt()
    private val rowGapPx = (4f * density).roundToInt()
    private var columns = 7
    private var rowHeightPx = (40f * density).roundToInt()

    /** 某一行实际格数：末行不足整行时按剩余格数均分，保证拉满整宽。 */
    private fun itemsInRow(row: Int): Int =
        minOf(columns, (childCount - row * columns).coerceAtLeast(1))

    private fun itemWidthPx(availableWidth: Int, items: Int): Int =
        ((availableWidth - gapPx * (items - 1)) / items).coerceAtLeast(1)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val narrow = resources.configuration.screenWidthDp < 360
        columns = if (narrow) 4 else 7
        rowHeightPx = (40f * density).roundToInt()
        val availableWidth = MeasureSpec.getSize(widthMeasureSpec)
            .takeIf { MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED }
            ?: (316f * density).roundToInt()
        val childHeightSpec = MeasureSpec.makeMeasureSpec(rowHeightPx, MeasureSpec.EXACTLY)
        for (index in 0 until childCount) {
            val itemWidth = itemWidthPx(availableWidth, itemsInRow(index / columns))
            val childWidthSpec = MeasureSpec.makeMeasureSpec(itemWidth, MeasureSpec.EXACTLY)
            getChildAt(index).measure(childWidthSpec, childHeightSpec)
        }
        val rows = (childCount + columns - 1) / columns
        val desiredHeight = rows * rowHeightPx + (rows - 1).coerceAtLeast(0) * rowGapPx
        setMeasuredDimension(
            resolveSize(availableWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val width = right - left
        val rows = (childCount + columns - 1) / columns
        for (row in 0 until rows) {
            val itemWidth = itemWidthPx(width, itemsInRow(row))
            val childTop = row * (rowHeightPx + rowGapPx)
            for (column in 0 until itemsInRow(row)) {
                val index = row * columns + column
                val childLeft = column * (itemWidth + gapPx)
                // 每行最后一格贴齐右缘，整数均分余数由它吸收，不留尾巴。
                val childRight = if (column == itemsInRow(row) - 1) {
                    width
                } else {
                    childLeft + itemWidth
                }
                getChildAt(index).layout(
                    childLeft,
                    childTop,
                    childRight,
                    childTop + rowHeightPx,
                )
            }
        }
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams =
        LayoutParams(context, attrs)

    override fun generateLayoutParams(p: LayoutParams?): LayoutParams =
        LayoutParams(p)
}
