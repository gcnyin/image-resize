package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * 响应式与剪裁四角回归：
 * - 竖屏底部工作台 / 手机横屏右侧工具栏 / 宽屏底部限宽 744dp；
 * - 320dp 窄屏比例条换成 4+3 两行；
 * - 所有模式 photoFrame 均为 0dp 直角且不裁切（真实照片预览与输出一致）；
 * - 居中的 photoFrame 与 cropOverlay 不同父节点，映射后的选区必须与真实绘制矩形重合。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResponsiveLayoutTest {

    private fun setup(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun editorArea(activity: MainActivity): LinearLayout =
        activity.findViewById<View>(R.id.canvasHost).parent as LinearLayout

    private fun layOut(activity: MainActivity, width: Int, height: Int) {
        val root = activity.findViewById<View>(android.R.id.content)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
    }

    private fun settleLayout(activity: MainActivity, width: Int, height: Int) {
        repeat(3) {
            layOut(activity, width, height)
            ShadowLooper.idleMainLooper()
        }
    }

    private fun loadBitmap(activity: MainActivity, width: Int = 240, height: Int = 320) {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        activity.applyLoadedImage(
            LoadedImage(
                bitmap = bitmap,
                sourceWidth = width,
                sourceHeight = height,
                sourceFileBytes = 1024L,
                format = ImageFormat.Kind.JPEG,
                webpLossless = false,
            ),
            displayName = "test_image.jpg",
        )
        activity.endBusy()
    }

    private fun outlineRadius(view: View): Float {
        val outline = Outline()
        view.outlineProvider.getOutline(view, outline)
        return outline.radius
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun portrait_usesBottomPanel() {
        val activity = setup()
        assertEquals(LinearLayout.VERTICAL, editorArea(activity).orientation)
        val lp = activity.findViewById<View>(R.id.panelHost)
            .layoutParams as LinearLayout.LayoutParams
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.width)
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, lp.height)
        assertEquals(0f, lp.weight)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-mdpi")
    fun landscape_usesSidePanel() {
        val activity = setup()
        assertEquals(LinearLayout.HORIZONTAL, editorArea(activity).orientation)
        val panelHost = activity.findViewById<View>(R.id.panelHost)
        val lp = panelHost.layoutParams as LinearLayout.LayoutParams
        assertEquals(
            activity.resources.getDimensionPixelSize(R.dimen.panel_side_width),
            lp.width,
        )
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.height)
        val canvasLp = activity.findViewById<View>(R.id.canvasHost)
            .layoutParams as LinearLayout.LayoutParams
        assertEquals(1f, canvasLp.weight)
        assertEquals(0, canvasLp.width)
        assertTrue("横屏时画布应吃掉剩余宽度", canvasLp.weight > 0f)
        val panelLp = activity.findViewById<View>(R.id.panel).layoutParams
            as android.widget.FrameLayout.LayoutParams
        assertEquals(Gravity.CENTER_VERTICAL, panelLp.gravity)
    }

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-mdpi")
    fun landscape_feedbackToastStaysInCanvasColumn() {
        val activity = setup()
        loadBitmap(activity)
        settleLayout(activity, 780, 360)
        activity.showFeedback("已向右旋转 90°", MainActivity.FeedbackKind.SUCCESS)
        settleLayout(activity, 780, 360)

        val canvas = activity.findViewById<View>(R.id.canvasHost)
        val toast = activity.findViewById<View>(R.id.feedbackToast)
        assertTrue(toast.width > 0 && toast.height > 0)
        assertTrue("横屏反馈不得压到右侧工作台", toast.right <= canvas.right)
        assertTrue("横屏反馈不得跑出屏幕底部", toast.bottom <= 360)
        assertTrue(toast.top >= 0)
    }

    @Test
    @Config(qualifiers = "w900dp-h1280dp-mdpi")
    fun wideScreen_capsBottomPanelWidth() {
        val activity = setup()
        assertEquals(LinearLayout.VERTICAL, editorArea(activity).orientation)
        val lp = activity.findViewById<View>(R.id.panelHost)
            .layoutParams as LinearLayout.LayoutParams
        assertEquals(
            activity.resources.getDimensionPixelSize(R.dimen.panel_max_width),
            lp.width,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun narrow320_ratioRailWrapsIntoTwoRows() {
        val activity = setup()
        loadBitmap(activity)
        settleLayout(activity, 320, 640)

        val rail = activity.findViewById<View>(R.id.ratioRail)
        assertEquals(2 * 40 + 4, rail.height)
        val tops = mutableSetOf<Int>()
        val ids = listOf(
            R.id.btnRatioFree,
            R.id.btnRatioOriginal,
            R.id.btnRatioSquare,
            R.id.btnRatio43,
            R.id.btnRatio34,
            R.id.btnRatio169,
            R.id.btnRatio916,
        )
        ids.forEach { id ->
            val child = rail.findViewById<View>(id)
            assertTrue("窄屏比例格宽度不得小于 44dp", child.width >= 44)
            assertTrue("窄屏比例格高度不得小于 40dp", child.height >= 40)
            assertTrue("比例格不得横向溢出", child.right <= rail.width)
            tops += child.top
        }
        assertEquals("320dp 下 7 个比例应按 4+3 两行排列", 2, tops.size)
        val secondRowFirst = rail.findViewById<View>(R.id.btnRatio34)
        val firstRowFirst = rail.findViewById<View>(R.id.btnRatioFree)
        assertTrue(
            "窄屏第二行 3 格应按整行均分、宽于第一行",
            secondRowFirst.width > firstRowFirst.width,
        )
        assertEquals(
            "窄屏最后一格应贴齐轨道右缘",
            rail.width,
            rail.findViewById<View>(R.id.btnRatio916).right,
        )
        val sheetContent = activity.findViewById<View>(R.id.sheetContent)
        assertTrue("换行后工作台内容应自然增高", sheetContent.height >= 144)
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-mdpi")
    fun systemBars_insetsRespectEdgeToEdgeLayout() {
        val activity = setup()
        val root = activity.findViewById<View>(R.id.root)
        val panel = activity.findViewById<View>(R.id.panel)
        val panelHost = activity.findViewById<View>(R.id.panelHost)
        val emptyInner = activity.findViewById<View>(R.id.emptyInner)
        val density = activity.resources.displayMetrics.density
        val left = (12f * density).toInt()
        val top = (24f * density).toInt()
        val right = (8f * density).toInt()
        val bottom = (24f * density).toInt()
        val bars = Insets.of(left, top, right, bottom)
        val compat = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(), bars)
            .setInsets(WindowInsetsCompat.Type.displayCutout(), bars)
            .build()
        root.dispatchApplyWindowInsets(compat.toWindowInsets()!!)

        assertEquals(left, root.paddingLeft)
        assertEquals(top, root.paddingTop)
        assertEquals(right, root.paddingRight)
        assertEquals("底部 inset 不压在 root 上，由工作台背景承接", 0, root.paddingBottom)
        assertEquals(0, panelHost.paddingBottom)
        assertEquals(
            activity.resources.getDimensionPixelSize(R.dimen.sheet_bottom_padding) + bottom,
            panel.paddingBottom,
        )
        assertEquals(
            activity.resources.getDimensionPixelSize(R.dimen.empty_bottom_padding) + bottom,
            emptyInner.paddingBottom,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun cropMode_usesSharpCornersAndOverlayWithoutClipping() {
        val activity = setup()
        loadBitmap(activity)
        val root = activity.findViewById<View>(android.R.id.content)
        val width = 1080
        val height = 2340
        settleLayout(activity, width, height)

        val canvas = activity.findViewById<View>(R.id.canvasHost)
        val photoFrame = activity.findViewById<View>(R.id.photoFrame)
        val ivImage = activity.findViewById<ImageView>(R.id.ivImage)
        val overlay = activity.findViewById<CropOverlayView>(R.id.cropOverlay)

        assertSame("photoFrame 与覆盖层都直接位于 canvasHost", canvas, photoFrame.parent)
        assertSame(canvas, overlay.parent)
        assertEquals(Gravity.CENTER, (photoFrame.layoutParams as android.widget.FrameLayout.LayoutParams).gravity)
        assertTrue("photoFrame 应居中留出左右空间", photoFrame.left > 0 && photoFrame.right < canvas.width)
        assertTrue("照片字体 / 容器内 ivImage 不得自己裁圆角", ivImage.background == null)
        assertFalse(ivImage.clipToOutline)
        assertFalse("剪裁态 photoFrame 必须关闭圆角裁切", photoFrame.clipToOutline)
        assertEquals("剪裁态圆角半径必须为 0dp", 0f, outlineRadius(photoFrame), 0.01f)

        // 居中容器 -> 覆盖层坐标映射：与 ImageView 实际绘制矩形严格重合。
        val drawable = ivImage.drawable!!
        val expected = RectF(0f, 0f, drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat())
        ivImage.imageMatrix.mapRect(expected)
        val ivLoc = IntArray(2)
        val overlayLoc = IntArray(2)
        ivImage.getLocationInWindow(ivLoc)
        overlay.getLocationInWindow(overlayLoc)
        expected.offset(
            (ivLoc[0] - overlayLoc[0]).toFloat(),
            (ivLoc[1] - overlayLoc[1]).toFloat(),
        )
        val actual = overlay.imageDisplayRectForTest()
        assertEquals("映射后的 left 偏移", expected.left, actual.left, 1.5f)
        assertEquals("映射后的 top 偏移", expected.top, actual.top, 1.5f)
        assertEquals("映射后的 right 偏移", expected.right, actual.right, 1.5f)
        assertEquals("映射后的 bottom 偏移", expected.bottom, actual.bottom, 1.5f)
        assertTrue("覆盖层矩形必须落在画布内", actual.left > 0f && actual.right < canvas.width)

        activity.findViewById<View>(R.id.rbResize).performClick()
        ShadowLooper.idleMainLooper()
        settleLayout(activity, width, height)
        assertFalse("缩放模式照片必须直角且关闭圆角裁切", photoFrame.clipToOutline)
        assertEquals("缩放模式圆角半径必须为 0dp", 0f, outlineRadius(photoFrame), 0.01f)
        assertFalse("ivImage 仍不持有裁切", ivImage.clipToOutline)

        activity.findViewById<View>(R.id.rbRotate).performClick()
        ShadowLooper.idleMainLooper()
        settleLayout(activity, width, height)
        assertFalse("旋转模式照片必须直角且关闭圆角裁切", photoFrame.clipToOutline)
        assertEquals("旋转模式圆角半径必须为 0dp", 0f, outlineRadius(photoFrame), 0.01f)

        activity.findViewById<View>(R.id.rbCrop).performClick()
        ShadowLooper.idleMainLooper()
        settleLayout(activity, width, height)
        assertFalse("切回剪裁必须关闭圆角裁切", photoFrame.clipToOutline)
        assertEquals("切回剪裁圆角必须归零", 0f, outlineRadius(photoFrame), 0.01f)

        // 确保 root 有实际尺寸，防止测试本身空跑。
        assertTrue(root.width == width && root.height == height)
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp-xxhdpi")
    fun modeSwitch_keepsSheetContentHeightAndCtaBaselineStable() {
        val activity = setup()
        loadBitmap(activity)
        settleLayout(activity, 1080, 2340)

        val sheetContent = activity.findViewById<View>(R.id.sheetContent)
        val ctaSlot = activity.findViewById<View>(R.id.ctaSlot)
        val baselineHeight = sheetContent.height
        val baselineTop = ctaSlot.top
        assertTrue(
            "内容区至少满足最小高度（含 48dp 滑杆触控带）",
            baselineHeight >= activity.resources.getDimensionPixelSize(R.dimen.sheet_content_min_height),
        )

        for (modeId in listOf(R.id.rbResize, R.id.rbRotate, R.id.rbCrop)) {
            activity.findViewById<View>(modeId).performClick()
            ShadowLooper.idleMainLooper()
            settleLayout(activity, 1080, 2340)
            assertEquals(
                "切换模式不应改变内容区高度: mode=$modeId",
                baselineHeight,
                sheetContent.height,
            )
            assertEquals(
                "切换模式不应推动主 CTA / 摘要槽位: mode=$modeId",
                baselineTop,
                ctaSlot.top,
            )
        }
    }
}
