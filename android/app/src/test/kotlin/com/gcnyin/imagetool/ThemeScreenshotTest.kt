package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream

/**
 * 用 Robolectric 原生图形渲染主界面：夜拍 / 日光、空态、选图后的三模式、
 * 320dp 窄屏与横屏响应式布局，输出 PNG 到 app/build/reports/screenshots/。
 * 剪裁截图按新增规则必须看到照片四角为直角；旧示意图圆角不作为基准。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xxhdpi")
class ThemeScreenshotTest {

    @Test
    fun lightEmpty() = render("light-empty")

    @Test
    @Config(qualifiers = "+night")
    fun darkEmpty() = render("dark-empty")

    @Test
    fun lightCrop() = render("light-crop", loaded = true, ratio = R.id.btnRatio43)

    @Test
    @Config(qualifiers = "+night")
    fun darkCrop() = render("dark-crop", loaded = true, ratio = R.id.btnRatio43)

    @Test
    fun lightResize() = render(
        "light-resize",
        loaded = true,
        mode = R.id.rbResize,
        percent = R.id.btn75,
    )

    @Test
    @Config(qualifiers = "+night")
    fun darkResize() = render(
        "dark-resize",
        loaded = true,
        mode = R.id.rbResize,
        percent = R.id.btn75,
    )

    @Test
    fun lightRotate() = render("light-rotate", loaded = true, mode = R.id.rbRotate)

    @Test
    @Config(qualifiers = "+night")
    fun darkRotate() = render("dark-rotate", loaded = true, mode = R.id.rbRotate)

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun lightNarrow320() = render(
        "light-narrow320",
        loaded = true,
        ratio = R.id.btnRatio43,
        width = 320,
        height = 640,
    )

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun lightNarrow320Empty() = render(
        "light-narrow320-empty",
        width = 320,
        height = 640,
    )

    @Test
    @Config(qualifiers = "w780dp-h360dp-land-mdpi")
    fun lightLandscape() = render(
        "light-landscape",
        loaded = true,
        mode = R.id.rbResize,
        width = 780,
        height = 360,
    )

    @Test
    @Config(qualifiers = "+night")
    fun darkSavedToast() = render(
        "dark-saved",
        loaded = true,
        ratio = R.id.btnRatio43,
        savedKb = 1024,
    )

    private fun render(
        tag: String,
        loaded: Boolean = false,
        mode: Int? = null,
        ratio: Int? = null,
        percent: Int? = null,
        savedKb: Int? = null,
        width: Int = 1080,
        height: Int = 2340,
    ) {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        if (loaded) {
            val file = File("../test_img/sample_q85.jpg")
            assumeTrue("test_img 样例缺失", file.exists())
            val bitmap = BitmapFactory.decodeFile(file.absolutePath)
            activity.applyLoadedImage(
                LoadedImage(
                    bitmap = bitmap,
                    sourceWidth = bitmap.width,
                    sourceHeight = bitmap.height,
                    sourceFileBytes = file.length(),
                    format = ImageFormat.Kind.JPEG,
                    webpLossless = false,
                ),
                displayName = "lake_frame.jpg",
            )
            activity.endBusy()
        }
        val root = activity.findViewById<View>(android.R.id.content)
        layout(root, width, height)
        ShadowLooper.idleMainLooper()
        layout(root, width, height)
        ShadowLooper.idleMainLooper()

        mode?.let { activity.findViewById<View>(it).performClick() }
        ratio?.let { activity.findViewById<View>(it).performClick() }
        percent?.let { activity.findViewById<View>(it).performClick() }
        ShadowLooper.idleMainLooper()
        layout(root, width, height)
        ShadowLooper.idleMainLooper()
        layout(root, width, height)

        savedKb?.let { kb ->
            activity.showFeedback(
                activity.getString(R.string.saved_to_gallery, kb),
                MainActivity.FeedbackKind.SUCCESS,
                detail = "Pictures/图片工具/图片工具_1.jpg",
            )
            ShadowLooper.idleMainLooper()
            layout(root, width, height)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val out = File("build/reports/screenshots/$tag.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENSHOT " + out.absolutePath)
    }

    private fun layout(root: View, width: Int, height: Int) {
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
    }
}
