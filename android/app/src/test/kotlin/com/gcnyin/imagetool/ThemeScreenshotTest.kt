package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * 用 Robolectric 原生图形把主界面渲染成 PNG（浅色 / 深色、空态 / 选图后各模式，
 * 以及窄屏与横屏响应式布局），输出到 app/build/reports/screenshots/，
 * 便于没有模拟器时人工核对配色与布局。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w393dp-h852dp-xxhdpi")
class ThemeScreenshotTest {

    @Test
    fun light() = render("light")

    @Test
    @Config(qualifiers = "+night")
    fun dark() = render("dark")

    @Test
    fun lightCropLoaded() = render("light-crop", loaded = true)

    @Test
    fun lightResizeLoaded() = render("light-resize", loaded = true, mode = R.id.rbResize)

    @Test
    fun lightRotateLoaded() = render("light-rotate", loaded = true, mode = R.id.rbRotate)

    @Test
    @Config(qualifiers = "+night")
    fun darkCropLoaded() = render("dark-crop", loaded = true)

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun lightNarrow320() = render("light-narrow320", loaded = true, width = 320, height = 640)

    @Test
    @Config(qualifiers = "w852dp-h393dp-land-xhdpi")
    fun lightLandscape() = render("light-landscape", loaded = true, width = 1704, height = 786)

    private fun render(
        tag: String,
        loaded: Boolean = false,
        mode: Int? = null,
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
            )
            activity.endBusy()
            mode?.let { activity.findViewById<View>(it).performClick() }
        }
        val root = activity.findViewById<View>(android.R.id.content)
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bitmap))
        val out = File("build/reports/screenshots/$tag.png")
        out.parentFile?.mkdirs()
        FileOutputStream(out).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("SCREENSHOT " + out.absolutePath)
    }
}
