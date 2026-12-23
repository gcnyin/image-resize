package com.gcnyin.imagetool

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import kotlin.math.max
import kotlin.math.min

/**
 * 剪裁选框覆盖层。
 *
 * 在 [imageRect]（图片显示区域，视图坐标）内维护一个可拖动、可缩放的选框，
 * 对外以相对图片的归一化坐标 [0,1] 暴露，与位图实际尺寸解耦。
 *
 * 手势：拖动四角缩放选框；在选框内拖动整体移动；在选框外按下并拖动重新框选。
 */
class CropOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private enum class DragMode { NONE, MOVE, TL, TR, BL, BR, NEW }

    /** 图片显示区域（视图坐标），空矩形表示没有图片。 */
    private val imageRect = RectF()

    /** 选框，归一化到 imageRect 的 [0,1] 区间。 */
    private val cropNorm = RectF(0f, 0f, 1f, 1f)
    private val dragStartNorm = RectF()

    /** 比例约束按工作图像素计算，而不是按显示区域的宽高计算。 */
    private var selectedRatio = CropAspectRatio.FREE
    private var bitmapWidth = 0
    private var bitmapHeight = 0

    private val downPoint = PointF()
    private val moveOffset = PointF()
    private var mode = DragMode.NONE

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val minSizePx = density * 48f
    private val cornerLenPx = density * 20f
    private val cornerPath = Path()

    // 覆盖层画在照片上而不是应用背景上，因此这组颜色不随深浅色主题变化，
    // 但统一走资源，便于以后调整。
    private val dimPaint = Paint().apply {
        color = ContextCompat.getColor(context, R.color.crop_dim)
        style = Paint.Style.FILL
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.crop_border)
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val cornerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.crop_handle_shadow)
        style = Paint.Style.STROKE
        strokeWidth = density * 4.2f
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.MITER
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.crop_handle)
        style = Paint.Style.STROKE
        strokeWidth = density * 2.5f
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.MITER
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.crop_grid)
        style = Paint.Style.STROKE
        strokeWidth = density
    }

    /** 选框变化回调（归一化坐标）。 */
    var onCropChanged: ((RectF) -> Unit)? = null

    /**
     * 更新图片显示区域与工作图像素尺寸；传 null 表示没有图片。
     * 图片尺寸变化时按当前比例重新居中，自由比例则复位全图。
     */
    fun setImageRect(rect: RectF?, bitmapWidth: Int = 0, bitmapHeight: Int = 0) {
        val previous = cropRect()
        val hadImage = !imageRect.isEmpty
        val sizeChanged = this.bitmapWidth != bitmapWidth || this.bitmapHeight != bitmapHeight
        if (rect == null) imageRect.setEmpty() else imageRect.set(rect)
        this.bitmapWidth = bitmapWidth
        this.bitmapHeight = bitmapHeight
        when {
            rect == null || bitmapWidth <= 0 || bitmapHeight <= 0 ->
                cropNorm.set(0f, 0f, 1f, 1f)

            selectedRatio == CropAspectRatio.FREE ->
                if (!hadImage || sizeChanged) cropNorm.set(0f, 0f, 1f, 1f)

            !hadImage || sizeChanged ->
                setCropNorm(CropMath.centeredNorm(selectedRatio, bitmapWidth, bitmapHeight))
        }
        invalidate()
        if (previous != cropRect()) notifyChanged()
    }

    /** 切换比例约束；非自由比例会立即给出居中的最大整数像素选区。 */
    fun setAspectRatio(ratio: CropAspectRatio) {
        if (selectedRatio == ratio) return
        selectedRatio = ratio
        if (ratio != CropAspectRatio.FREE && !imageRect.isEmpty &&
            bitmapWidth > 0 && bitmapHeight > 0
        ) {
            setCropNorm(CropMath.centeredNorm(ratio, bitmapWidth, bitmapHeight))
        }
        invalidate()
        notifyChanged()
    }

    fun selectedAspectRatio(): CropAspectRatio = selectedRatio

    /** 按当前比例重新居中；自由比例即全图。 */
    fun recenterToAspect() {
        if (!imageRect.isEmpty && bitmapWidth > 0 && bitmapHeight > 0) {
            setCropNorm(CropMath.centeredNorm(selectedRatio, bitmapWidth, bitmapHeight))
        }
        invalidate()
        notifyChanged()
    }

    /** 选框重置为全图，并切回自由比例。 */
    fun resetToFull() {
        selectedRatio = CropAspectRatio.FREE
        cropNorm.set(0f, 0f, 1f, 1f)
        invalidate()
        notifyChanged()
    }

    /** 当前选框（归一化坐标）副本。 */
    fun cropRectNorm(): RectF = RectF(cropNorm)

    /** 仅供布局回归测试读取：当前映射到覆盖层本地的图片显示矩形。 */
    internal fun imageDisplayRectForTest(): RectF = RectF(imageRect)

    private fun cropRect(): CropRect = CropRect(cropNorm.left, cropNorm.top, cropNorm.right, cropNorm.bottom)

    private fun setCropNorm(rect: CropRect) {
        cropNorm.set(rect.left, rect.top, rect.right, rect.bottom)
    }

    /** 归一化宽 / 归一化高；显示区域与位图同比例，因此需用像素宽高修正。 */
    private fun normalizedAspect(): Float? {
        if (selectedRatio == CropAspectRatio.FREE || bitmapWidth <= 0 || bitmapHeight <= 0) return null
        val units = selectedRatio.ratioUnits(bitmapWidth, bitmapHeight) ?: return null
        return units.first.toFloat() * bitmapHeight / (units.second.toFloat() * bitmapWidth)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (imageRect.isEmpty) return
        val c = pixelRect()
        // 压暗选框外区域
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, c.top, dimPaint)
        canvas.drawRect(imageRect.left, c.bottom, imageRect.right, imageRect.bottom, dimPaint)
        canvas.drawRect(imageRect.left, c.top, c.left, c.bottom, dimPaint)
        canvas.drawRect(c.right, c.top, imageRect.right, c.bottom, dimPaint)
        // 三分辅助线
        canvas.drawLine(c.left + c.width() / 3f, c.top, c.left + c.width() / 3f, c.bottom, gridPaint)
        canvas.drawLine(c.left + c.width() * 2f / 3f, c.top, c.left + c.width() * 2f / 3f, c.bottom, gridPaint)
        canvas.drawLine(c.left, c.top + c.height() / 3f, c.right, c.top + c.height() / 3f, gridPaint)
        canvas.drawLine(c.left, c.top + c.height() * 2f / 3f, c.right, c.top + c.height() * 2f / 3f, gridPaint)
        // 1dp 细框与四角 L 形直角手柄（方头 + 斜接，无圆头）。
        canvas.drawRect(c, framePaint)
        drawCorner(canvas, c, left = true, top = true)
        drawCorner(canvas, c, left = false, top = true)
        drawCorner(canvas, c, left = true, top = false)
        drawCorner(canvas, c, left = false, top = false)
    }

    private fun drawCorner(canvas: Canvas, c: RectF, left: Boolean, top: Boolean) {
        drawCornerEdges(canvas, c, left, top, cornerShadowPaint)
        drawCornerEdges(canvas, c, left, top, cornerPaint)
    }

    private fun drawCornerEdges(
        canvas: Canvas,
        c: RectF,
        left: Boolean,
        top: Boolean,
        paint: Paint,
    ) {
        val x = if (left) c.left else c.right
        val y = if (top) c.top else c.bottom
        val dx = if (left) cornerLenPx else -cornerLenPx
        val dy = if (top) cornerLenPx else -cornerLenPx
        // 单个 L 必须连成一条 Path，Join.MITER 才会在拐角处生效。
        cornerPath.reset()
        cornerPath.moveTo(x + dx, y)
        cornerPath.lineTo(x, y)
        cornerPath.lineTo(x, y + dy)
        canvas.drawPath(cornerPath, paint)
    }

    private fun pixelRect(): RectF = RectF(
        imageRect.left + cropNorm.left * imageRect.width(),
        imageRect.top + cropNorm.top * imageRect.height(),
        imageRect.left + cropNorm.right * imageRect.width(),
        imageRect.top + cropNorm.bottom * imageRect.height(),
    )

    private fun normX(x: Float): Float = ((x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)

    private fun normY(y: Float): Float = ((y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)

    private fun minNormX(): Float = (minSizePx / imageRect.width()).coerceIn(0f, 1f)

    private fun minNormY(): Float = (minSizePx / imageRect.height()).coerceIn(0f, 1f)

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || imageRect.isEmpty) return false
        parent?.requestDisallowInterceptTouchEvent(true)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downPoint.set(event.x, event.y)
                dragStartNorm.set(cropNorm)
                val c = pixelRect()
                mode = hitCorner(event.x, event.y, c)
                    ?: if (c.contains(event.x, event.y)) {
                        moveOffset.set(event.x - c.left, event.y - c.top)
                        DragMode.MOVE
                    } else {
                        DragMode.NEW
                    }
                if (mode == DragMode.NEW) {
                    val x = normX(event.x)
                    val y = normY(event.y)
                    cropNorm.set(x, y, x, y)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    DragMode.MOVE -> {
                        val dx = (event.x - downPoint.x) / imageRect.width()
                        val dy = (event.y - downPoint.y) / imageRect.height()
                        val s = dragStartNorm
                        val left = (s.left + dx).coerceIn(0f, 1f - s.width())
                        val top = (s.top + dy).coerceIn(0f, 1f - s.height())
                        cropNorm.set(left, top, left + s.width(), top + s.height())
                    }

                    DragMode.TL, DragMode.TR, DragMode.BL, DragMode.BR ->
                        resizeCorner(mode, event.x, event.y)

                    DragMode.NEW -> {
                        val x0 = normX(downPoint.x)
                        val y0 = normY(downPoint.y)
                        val x1 = normX(event.x)
                        val y1 = normY(event.y)
                        val aspect = normalizedAspect()
                        if (aspect == null) {
                            cropNorm.set(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1))
                        } else {
                            setCropNorm(
                                CropMath.resizeFromAnchor(
                                    CropPoint(x0, y0),
                                    CropPoint(x1, y1),
                                    aspect,
                                    minNormX(),
                                    minNormY(),
                                ),
                            )
                        }
                    }

                    DragMode.NONE -> Unit
                }
                invalidate()
                notifyChanged()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == DragMode.NEW &&
                    (cropNorm.width() < minNormX() || cropNorm.height() < minNormY())
                ) {
                    // 点击空白或拖动距离过小：恢复原选框
                    cropNorm.set(dragStartNorm)
                }
                mode = DragMode.NONE
                invalidate()
                notifyChanged()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun resizeCorner(mode: DragMode, eventX: Float, eventY: Float) {
        val start = dragStartNorm
        val anchor = when (mode) {
            DragMode.TL -> CropPoint(start.right, start.bottom)
            DragMode.TR -> CropPoint(start.left, start.bottom)
            DragMode.BL -> CropPoint(start.right, start.top)
            DragMode.BR -> CropPoint(start.left, start.top)
            else -> return
        }
        val aspect = normalizedAspect()
        if (aspect != null) {
            var x = normX(eventX)
            var y = normY(eventY)
            if (mode == DragMode.TL || mode == DragMode.BL) x = x.coerceIn(0f, anchor.x)
            else x = x.coerceIn(anchor.x, 1f)
            if (mode == DragMode.TL || mode == DragMode.TR) y = y.coerceIn(0f, anchor.y)
            else y = y.coerceIn(anchor.y, 1f)
            setCropNorm(
                CropMath.resizeFromAnchor(
                    anchor,
                    CropPoint(x, y),
                    aspect,
                    minNormX(),
                    minNormY(),
                ),
            )
            return
        }

        when (mode) {
            DragMode.TL -> {
                cropNorm.left = normX(eventX).coerceIn(0f, start.right - minNormX())
                cropNorm.top = normY(eventY).coerceIn(0f, start.bottom - minNormY())
            }

            DragMode.TR -> {
                cropNorm.right = normX(eventX).coerceIn(start.left + minNormX(), 1f)
                cropNorm.top = normY(eventY).coerceIn(0f, start.bottom - minNormY())
            }

            DragMode.BL -> {
                cropNorm.left = normX(eventX).coerceIn(0f, start.right - minNormX())
                cropNorm.bottom = normY(eventY).coerceIn(start.top + minNormY(), 1f)
            }

            DragMode.BR -> {
                cropNorm.right = normX(eventX).coerceIn(start.left + minNormX(), 1f)
                cropNorm.bottom = normY(eventY).coerceIn(start.top + minNormY(), 1f)
            }

            else -> Unit
        }
    }

    private fun hitCorner(x: Float, y: Float, c: RectF): DragMode? {
        // 48dp 直径热区，大于 20dp 的可见 L 把手。
        val radius = maxOf(touchSlop * 2f, density * 24f)
        fun near(px: Float, py: Float): Boolean =
            (x - px) * (x - px) + (y - py) * (y - py) <= radius * radius
        return when {
            near(c.left, c.top) -> DragMode.TL
            near(c.right, c.top) -> DragMode.TR
            near(c.left, c.bottom) -> DragMode.BL
            near(c.right, c.bottom) -> DragMode.BR
            else -> null
        }
    }

    private fun notifyChanged() {
        onCropChanged?.invoke(RectF(cropNorm))
    }
}
