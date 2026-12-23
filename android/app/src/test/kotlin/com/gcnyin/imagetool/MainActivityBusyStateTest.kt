package com.gcnyin.imagetool

import android.graphics.Bitmap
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
@Config(sdk = [34])
class MainActivityBusyStateTest {

    private fun setupActivityWithImage(width: Int = 4, height: Int = 2): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val loaded = LoadedImage(
            bitmap = bitmap,
            sourceWidth = width,
            sourceHeight = height,
            sourceFileBytes = 1024L,
            format = ImageFormat.Kind.PNG,
            webpLossless = false,
        )
        activity.applyLoadedImage(loaded)
        activity.endBusy()
        return activity
    }

    private fun controls(activity: MainActivity): List<View> = listOf(
        R.id.btnSave,
        R.id.btnPick,
        R.id.btnRotateLeft,
        R.id.btnRotateRight,
        R.id.btnApplyCrop,
        R.id.btnApplyResize,
        R.id.rbCrop,
        R.id.rbResize,
        R.id.rbRotate,
    ).map { activity.findViewById(it) }

    @Test
    fun fastOperation_doesNotDisableControls() {
        val activity = setupActivityWithImage()
        val views = controls(activity)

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
        val views = controls(activity)
        val tvInfo = activity.findViewById<TextView>(R.id.tvInfo)
        val busyIndicator = activity.findViewById<View>(R.id.busyIndicator)
        val emptyCard = activity.findViewById<View>(R.id.emptyCard)

        activity.beginBusy(showLoadingInfo = true)
        ShadowLooper.idleMainLooper(MainActivity.BUSY_UI_DELAY_MS, TimeUnit.MILLISECONDS)

        views.forEach { assertFalse("超过延迟阈值后控件应置灰: ${it.id}", it.isEnabled) }
        assertEquals(activity.getString(R.string.loading), tvInfo.text.toString())
        assertEquals(View.VISIBLE, busyIndicator.visibility)
        assertEquals(View.GONE, emptyCard.visibility)

        activity.endBusy()
        views.forEach { assertTrue("忙碌结束后控件应恢复可用: ${it.id}", it.isEnabled) }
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
    fun emptyState_showsCardAndHidesEditorControls() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.emptyCard).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.cropControls).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.busyIndicator).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.panelHost).visibility)
    }

    @Test
    fun loadedImage_hidesEmptyStateAndShowsCropControls() {
        val activity = setupActivityWithImage()

        assertEquals(View.GONE, activity.findViewById<View>(R.id.emptyCard).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.cropControls).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.busyIndicator).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.panelHost).visibility)
    }

    @Test
    fun feedbackToast_showsMessageAndAutoDismisses() {
        val activity = setupActivityWithImage()
        val toast = activity.findViewById<View>(R.id.feedbackToast)
        val toastText = activity.findViewById<TextView>(R.id.toastText)

        // 缩放进度默认 100%，点击「应用缩放」应给出提示而不是执行操作。
        activity.findViewById<View>(R.id.btnApplyResize).performClick()

        assertEquals(View.VISIBLE, toast.visibility)
        assertEquals(activity.getString(R.string.resize_no_change), toastText.text.toString())
        ShadowLooper.idleMainLooper(3999, TimeUnit.MILLISECONDS)
        assertEquals(View.VISIBLE, toast.visibility)
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, toast.visibility)
    }
}
