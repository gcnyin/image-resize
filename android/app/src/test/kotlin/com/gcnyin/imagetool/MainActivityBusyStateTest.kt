package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.RectF
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-mdpi")
class MainActivityBusyStateTest {

    private fun setupActivityWithImage(
        width: Int = 400,
        height: Int = 200,
        format: ImageFormat.Kind = ImageFormat.Kind.PNG,
        displayName: String? = "lake_frame.jpg",
    ): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val loaded = LoadedImage(
            bitmap = bitmap,
            sourceWidth = width,
            sourceHeight = height,
            sourceFileBytes = 1024L,
            format = format,
            webpLossless = false,
        )
        activity.applyLoadedImage(loaded, displayName)
        activity.endBusy()
        return activity
    }

    /** 让剪裁与缩放 CTA 都进入可点击态，便于验证忙碌延迟对它们的禁用 / 恢复。 */
    private fun prepareChangedImageActions(activity: MainActivity) {
        val overlay = activity.findViewById<CropOverlayView>(R.id.cropOverlay)
        overlay.setImageRect(RectF(0f, 0f, 400f, 200f), 400, 200)
        activity.findViewById<View>(R.id.btnRatio43).performClick()
        activity.findViewById<View>(R.id.btn50).performClick()
    }

    private fun interactiveControls(activity: MainActivity): List<View> = listOf(
        R.id.btnSave,
        R.id.btnPick,
        R.id.btnFull,
        R.id.btnRotateLeft,
        R.id.btnRotateRight,
        R.id.btnApplyCrop,
        R.id.btnApplyResize,
        R.id.rbCrop,
        R.id.rbResize,
        R.id.rbRotate,
        R.id.btnRatioFree,
        R.id.btnRatioOriginal,
        R.id.btnRatioSquare,
        R.id.btnRatio43,
        R.id.btnRatio34,
        R.id.btnRatio169,
        R.id.btnRatio916,
        R.id.btn25,
        R.id.btn50,
        R.id.btn75,
        R.id.seekPercent,
    ).map { activity.findViewById(it) }

    @Test
    fun fastOperation_doesNotDisableControls() {
        val activity = setupActivityWithImage()
        prepareChangedImageActions(activity)
        val views = interactiveControls(activity)
        views.forEach { assertTrue("准备态控件应可用: ${it.id}", it.isEnabled) }

        activity.beginBusy()
        views.forEach { assertTrue("开始忙碌时控件不应立刻置灰: ${it.id}", it.isEnabled) }

        ShadowLooper.idleMainLooper(MainActivity.BUSY_UI_DELAY_MS - 1, TimeUnit.MILLISECONDS)
        views.forEach { assertTrue("延迟时间内控件不应置灰: ${it.id}", it.isEnabled) }

        activity.endBusy()
        ShadowLooper.idleMainLooper(MainActivity.BUSY_UI_DELAY_MS, TimeUnit.MILLISECONDS)
        views.forEach { assertTrue("短操作结束后控件应保持可用: ${it.id}", it.isEnabled) }
    }

    @Test
    fun slowOperation_disablesControlsAfterDelayAndRestoresOnEnd() {
        val activity = setupActivityWithImage()
        prepareChangedImageActions(activity)
        val views = interactiveControls(activity)
        val busyIndicator = activity.findViewById<View>(R.id.busyIndicator)
        val emptyContent = activity.findViewById<View>(R.id.emptyContent)
        val cropOverlay = activity.findViewById<View>(R.id.cropOverlay)

        activity.beginBusy(showLoadingInfo = true)
        ShadowLooper.idleMainLooper(MainActivity.BUSY_UI_DELAY_MS, TimeUnit.MILLISECONDS)

        views.forEach { assertFalse("超过延迟阈值后控件应置灰: ${it.id}", it.isEnabled) }
        assertFalse("忙碌期间剪裁覆盖层也不得拖动", cropOverlay.isEnabled)
        assertEquals(View.VISIBLE, busyIndicator.visibility)
        assertEquals(View.GONE, emptyContent.visibility)

        activity.endBusy()
        views.forEach { assertTrue("忙碌结束后控件应恢复可用: ${it.id}", it.isEnabled) }
        assertTrue(cropOverlay.isEnabled)
        assertEquals(View.GONE, busyIndicator.visibility)
    }

    @Test
    fun busyState_ignoresReentrantClicksWhileVisuallyEnabled() {
        val activity = setupActivityWithImage()
        val btnRatioSquare = activity.findViewById<View>(R.id.btnRatioSquare)
        val btn50 = activity.findViewById<View>(R.id.btn50)
        val seekPercent = activity.findViewById<SeekBar>(R.id.seekPercent)

        activity.beginBusy()
        btnRatioSquare.performClick()
        btn50.performClick()
        assertFalse(btnRatioSquare.isSelected)
        assertEquals(100, seekPercent.progress)

        activity.endBusy()
        btnRatioSquare.performClick()
        btn50.performClick()
        assertTrue(btnRatioSquare.isSelected)
        assertEquals(50, seekPercent.progress)
    }

    @Test
    fun rotateClick_keepsControlsEnabledImmediately() {
        val activity = setupActivityWithImage(width = 4, height = 2)
        val rbRotate = activity.findViewById<View>(R.id.rbRotate)
        val btnRotateRight = activity.findViewById<View>(R.id.btnRotateRight)
        val btnSave = activity.findViewById<View>(R.id.btnSave)

        rbRotate.performClick()
        btnRotateRight.performClick()

        assertTrue(btnSave.isEnabled)
        assertTrue(btnRotateRight.isEnabled)
    }

    @Test
    fun emptyState_showsEmptyPageAndHidesEditorControls() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.emptyContent).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.emptyBrand).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.fileHeader).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.btnSave).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cropControls).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.busyIndicator).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.panelHost).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.feedbackToast).visibility)
    }

    @Test
    fun loadedImage_showsFileIdentityAndCropControls() {
        val activity = setupActivityWithImage(width = 400, height = 200, format = ImageFormat.Kind.JPEG)

        assertEquals(View.GONE, activity.findViewById<View>(R.id.emptyContent).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.emptyBrand).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.fileHeader).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btnSave).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cropControls).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.resizeControls).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.rotateSummary).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.panelHost).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.busyIndicator).visibility)
        assertEquals(
            "lake_frame.jpg",
            activity.findViewById<TextView>(R.id.tvFileName).text.toString(),
        )
        assertEquals(
            "更换图片：lake_frame.jpg",
            activity.findViewById<View>(R.id.fileHeader).contentDescription.toString(),
        )
        val meta = activity.findViewById<TextView>(R.id.tvFileMeta).text.toString()
        assertTrue(meta.contains("400 × 200"))
        assertTrue(meta.contains("JPEG"))
        assertFalse("全图选区时应用剪裁应禁用", activity.findViewById<View>(R.id.btnApplyCrop).isEnabled)
        assertFalse("100% 时应用缩放应禁用", activity.findViewById<View>(R.id.btnApplyResize).isEnabled)
    }

    @Test
    fun missingFileName_fallsBackToUnknown() {
        val activity = setupActivityWithImage(displayName = "   ")
        assertEquals(
            activity.getString(R.string.file_unknown),
            activity.findViewById<TextView>(R.id.tvFileName).text.toString(),
        )
    }

    @Test
    fun applyButtons_enableOnlyWhenSelectionChanges() {
        val activity = setupActivityWithImage()
        prepareChangedImageActions(activity)
        assertTrue(activity.findViewById<View>(R.id.btnApplyCrop).isEnabled)
        assertTrue(activity.findViewById<View>(R.id.btnApplyResize).isEnabled)

        activity.findViewById<View>(R.id.btnFull).performClick()
        assertFalse("点击全图后应用剪裁应禁用", activity.findViewById<View>(R.id.btnApplyCrop).isEnabled)
        assertTrue("全图后比例应回到自由", activity.findViewById<View>(R.id.btnRatioFree).isSelected)

        val seekPercent = activity.findViewById<SeekBar>(R.id.seekPercent)
        seekPercent.progress = 100
        assertFalse("100% 时应用缩放应禁用", activity.findViewById<View>(R.id.btnApplyResize).isEnabled)
        val btn75 = activity.findViewById<View>(R.id.btn75)
        btn75.performClick()
        assertTrue("75% 时应用缩放应可用", activity.findViewById<View>(R.id.btnApplyResize).isEnabled)
        assertTrue(btn75.isSelected)
    }

    @Test
    fun feedbackToast_successAutoDismissesAt4200ms() {
        val activity = setupActivityWithImage()
        val toast = activity.findViewById<View>(R.id.feedbackToast)
        val toastText = activity.findViewById<TextView>(R.id.toastText)

        activity.showFeedback("剪裁完成 · 400 × 200", MainActivity.FeedbackKind.SUCCESS)

        assertEquals(View.VISIBLE, toast.visibility)
        assertEquals("剪裁完成 · 400 × 200", toastText.text.toString())
        ShadowLooper.idleMainLooper(4199, TimeUnit.MILLISECONDS)
        assertEquals(View.VISIBLE, toast.visibility)
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, toast.visibility)
    }

    @Test
    fun feedbackToast_errorStaysFor6000ms() {
        val activity = setupActivityWithImage()
        val toast = activity.findViewById<View>(R.id.feedbackToast)
        val toastText = activity.findViewById<TextView>(R.id.toastText)

        activity.showFeedback("加载失败：文件损坏", MainActivity.FeedbackKind.ERROR)

        assertEquals(View.VISIBLE, toast.visibility)
        assertEquals("加载失败：文件损坏", toastText.text.toString())
        ShadowLooper.idleMainLooper(5999, TimeUnit.MILLISECONDS)
        assertEquals(View.VISIBLE, toast.visibility)
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, toast.visibility)
    }

    @Test
    fun feedbackToast_savedMessageUsesActualKbAndKeepsPathInDescription() {
        val activity = setupActivityWithImage()
        val toast = activity.findViewById<View>(R.id.feedbackToast)
        val toastText = activity.findViewById<TextView>(R.id.toastText)
        val message = activity.getString(R.string.saved_to_gallery, 123)

        activity.showFeedback(
            message,
            MainActivity.FeedbackKind.SUCCESS,
            detail = "Pictures/图片工具/图片工具_1.jpg",
        )

        assertEquals("已保存到相册 · 123 KB", toastText.text.toString())
        assertEquals("Pictures/图片工具/图片工具_1.jpg", toast.contentDescription.toString())
        assertEquals(View.VISIBLE, toast.visibility)
    }

    @Test
    fun emptyLoading_hidesEmptyStateAfterDelayAndShowsSpinner() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val emptyContent = activity.findViewById<View>(R.id.emptyContent)
        val busyIndicator = activity.findViewById<View>(R.id.busyIndicator)

        activity.beginBusy(showLoadingInfo = true)
        assertEquals(View.VISIBLE, emptyContent.visibility)
        ShadowLooper.idleMainLooper(MainActivity.BUSY_UI_DELAY_MS, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, emptyContent.visibility)
        assertEquals(View.VISIBLE, busyIndicator.visibility)

        activity.endBusy()
        assertEquals(View.VISIBLE, emptyContent.visibility)
        assertEquals(View.GONE, busyIndicator.visibility)
    }
}
