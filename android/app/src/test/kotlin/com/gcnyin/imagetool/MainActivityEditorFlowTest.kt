package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.RectF
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** 主流程烟测：真实点击后编辑协程完成，元数据、读数与反馈同步更新。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-mdpi")
class MainActivityEditorFlowTest {

    private fun setupActivity(width: Int = 400, height: Int = 200): MainActivity {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        activity.applyLoadedImage(
            LoadedImage(
                bitmap = bitmap,
                sourceWidth = width,
                sourceHeight = height,
                sourceFileBytes = 1024L,
                format = ImageFormat.Kind.PNG,
                webpLossless = false,
            ),
            displayName = "flow.png",
        )
        activity.endBusy()
        return activity
    }

    private fun waitUntil(
        activity: MainActivity,
        timeoutMs: Long = 4000,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            if (condition()) return true
            Thread.sleep(10)
        }
        ShadowLooper.idleMainLooper()
        return condition()
    }

    @Test
    fun resizeSlider_fiftyPercentIsCenteredAndPercentClampedAtTen() {
        val activity = setupActivity(400, 200)
        val seek = activity.findViewById<SeekBar>(R.id.seekPercent)
        assertEquals("滑杆行程为 0–100", 0, seek.min)
        assertEquals(100, seek.max)

        activity.findViewById<View>(R.id.btn50).performClick()
        assertEquals(50, seek.progress)
        val fractionAt50 = (seek.progress - seek.min).toFloat() / (seek.max - seek.min)
        assertEquals("50% 应位于行程正中央", 0.5f, fractionAt50, 0.001f)

        seek.progress = 5
        assertEquals(
            "拖到 10% 以下应钳回下限",
            MainActivity.MIN_RESIZE_PERCENT,
            seek.progress,
        )
    }

    @Test
    fun applyResize_updatesBitmapMetadataAndSuccessToast() {
        val activity = setupActivity(400, 200)
        val btn50 = activity.findViewById<View>(R.id.btn50)
        val btnApplyResize = activity.findViewById<View>(R.id.btnApplyResize)

        btn50.performClick()
        assertTrue(btnApplyResize.isEnabled)
        btnApplyResize.performClick()

        val meta = activity.findViewById<TextView>(R.id.tvFileMeta)
        val expected = activity.getString(R.string.file_meta, 200, 100, "PNG")
        assertTrue(
            "缩放操作应完成并刷新顶栏尺寸",
            waitUntil(activity) { meta.text.toString() == expected },
        )
        assertEquals(
            activity.getString(R.string.operation_done, activity.getString(R.string.mode_resize), 200, 100),
            activity.findViewById<TextView>(R.id.toastText).text.toString(),
        )
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.feedbackToast).visibility)
    }

    @Test
    fun applyRotate_updatesAngleSummaryAndRotatesMetadata() {
        val activity = setupActivity(400, 200)
        activity.findViewById<View>(R.id.rbRotate).performClick()
        assertEquals(
            activity.getString(R.string.rotate_angle_value, 0),
            activity.findViewById<TextView>(R.id.tvRotateAngle).text.toString(),
        )

        activity.findViewById<View>(R.id.btnRotateRight).performClick()
        val angle = activity.findViewById<TextView>(R.id.tvRotateAngle)

        assertTrue(
            "旋转完成后方向应更新为 90°",
            waitUntil(activity) {
                angle.text.toString() == activity.getString(R.string.rotate_angle_value, 90)
            },
        )
        assertEquals(
            activity.getString(R.string.rotate_size_value, 200, 400),
            activity.findViewById<TextView>(R.id.tvRotateSize).text.toString(),
        )
        assertEquals(
            activity.getString(R.string.file_meta, 200, 400, "PNG"),
            activity.findViewById<TextView>(R.id.tvFileMeta).text.toString(),
        )
        assertEquals(
            activity.getString(R.string.rotated_right),
            activity.findViewById<TextView>(R.id.toastText).text.toString(),
        )
    }

    @Test
    fun applyCrop_usesOverlaySelectionAndUpdatesMetadata() {
        val activity = setupActivity(400, 200)
        val overlay = activity.findViewById<CropOverlayView>(R.id.cropOverlay)
        overlay.setImageRect(RectF(0f, 0f, 400f, 200f), 400, 200)
        activity.findViewById<View>(R.id.btnRatio43).performClick()

        val norm = overlay.cropRectNorm()
        val selection = CropMath.pixelSelection(
            CropRect(norm.left, norm.top, norm.right, norm.bottom),
            400,
            200,
        )
        val fitted = CropMath.constrainedRect(CropAspectRatio.RATIO_4_3, 400, 200, selection)
        val btnApplyCrop = activity.findViewById<View>(R.id.btnApplyCrop)
        assertTrue(btnApplyCrop.isEnabled)
        btnApplyCrop.performClick()

        val meta = activity.findViewById<TextView>(R.id.tvFileMeta)
        val expected = activity.getString(
            R.string.file_meta,
            fitted.width,
            fitted.height,
            "PNG",
        )
        assertTrue(
            "剪裁操作应完成并刷新顶栏尺寸",
            waitUntil(activity) { meta.text.toString() == expected },
        )
        assertEquals(
            activity.getString(
                R.string.operation_done,
                activity.getString(R.string.mode_crop),
                fitted.width,
                fitted.height,
            ),
            activity.findViewById<TextView>(R.id.toastText).text.toString(),
        )
    }
}
