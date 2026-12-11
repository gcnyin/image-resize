package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ImageOpsTest {

    @Test
    fun rotate_clockwiseMovesPixels() {
        val src = directionalSource()
        val rotated = ImageOps.rotate(src, clockwise = true)

        assertEquals(3, rotated.width)
        assertEquals(3, rotated.height)
        assertPixels(
            rotated,
            listOf(
                Color.WHITE, Color.YELLOW, Color.RED,
                Color.DKGRAY, Color.CYAN, Color.GREEN,
                Color.LTGRAY, Color.MAGENTA, Color.BLUE,
            ),
        )
        assertFalse("旋转不应回收源图", src.isRecycled)
        rotated.recycle()
        src.recycle()
    }

    @Test
    fun rotate_counterClockwiseMovesPixels() {
        val src = directionalSource()
        val rotated = ImageOps.rotate(src, clockwise = false)

        assertEquals(3, rotated.width)
        assertEquals(3, rotated.height)
        assertPixels(
            rotated,
            listOf(
                Color.BLUE, Color.MAGENTA, Color.LTGRAY,
                Color.GREEN, Color.CYAN, Color.DKGRAY,
                Color.RED, Color.YELLOW, Color.WHITE,
            ),
        )
        assertFalse(src.isRecycled)
        rotated.recycle()
        src.recycle()
    }

    @Test
    fun rotate_nonSquareSwapsDimensionsInBothDirections() {
        val src = Bitmap.createBitmap(2, 3, Bitmap.Config.ARGB_8888)
        val clockwise = ImageOps.rotate(src, clockwise = true)
        val counterClockwise = ImageOps.rotate(src, clockwise = false)

        assertEquals(3, clockwise.width)
        assertEquals(2, clockwise.height)
        assertEquals(3, counterClockwise.width)
        assertEquals(2, counterClockwise.height)
        assertFalse(src.isRecycled)
        clockwise.recycle()
        counterClockwise.recycle()
        src.recycle()
    }

    @Test
    fun rotate_fourQuarterTurnsRestorePixelsWithoutRecyclingSource() {
        val src = directionalSource()
        var result = src
        repeat(4) {
            val previous = result
            result = ImageOps.rotate(previous, clockwise = true)
            if (previous !== src) previous.recycle()
        }

        assertEquals(src.width, result.width)
        assertEquals(src.height, result.height)
        assertPixels(
            result,
            listOf(
                Color.RED, Color.GREEN, Color.BLUE,
                Color.YELLOW, Color.CYAN, Color.MAGENTA,
                Color.WHITE, Color.DKGRAY, Color.LTGRAY,
            ),
        )
        assertFalse(src.isRecycled)
        result.recycle()
        src.recycle()
    }

    @Test
    fun crop_16by9OutputsExactSizeInsteadOfIndependentRounding() {
        val src = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val cropped = ImageOps.crop(
            src,
            RectF(0f, 0f, 0.5f, 0.5f),
            CropAspectRatio.RATIO_16_9,
        )

        // 200×150 若独立四舍五入仍为 200×150；最大精确 16:9 矩形是 192×108。
        assertEquals(192, cropped.width)
        assertEquals(108, cropped.height)
        cropped.recycle()
        src.recycle()
    }

    @Test
    fun crop_portraitRatioOutputsExactSize() {
        val src = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val cropped = ImageOps.crop(src, RectF(0f, 0f, 1f, 1f), CropAspectRatio.RATIO_9_16)

        assertEquals(162, cropped.width)
        assertEquals(288, cropped.height)
        cropped.recycle()
        src.recycle()
    }

    @Test
    fun crop_defaultRemainsCompatibleWithFreeformSelection() {
        val src = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
        val cropped = ImageOps.crop(src, RectF(0.25f, 0f, 0.75f, 1f))

        assertEquals(2, cropped.width)
        assertEquals(3, cropped.height)
        cropped.recycle()
        src.recycle()
    }

    @Test
    fun crop_fullMatchingRatioReturnsOriginalBitmap() {
        val src = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)

        assertSame(src, ImageOps.crop(src, RectF(0f, 0f, 1f, 1f), CropAspectRatio.RATIO_4_3))
        assertSame(src, ImageOps.crop(src, RectF(0f, 0f, 1f, 1f), CropAspectRatio.ORIGINAL))
        assertFalse(src.isRecycled)
        src.recycle()
    }

    @Test
    fun crop_tooSmallForRatioFallsBackToOriginalSelection() {
        val src = Bitmap.createBitmap(20, 10, Bitmap.Config.ARGB_8888)
        val cropped = ImageOps.crop(
            src,
            RectF(0f, 0f, 0.75f, 1f),
            CropAspectRatio.RATIO_16_9,
        )

        assertEquals(15, cropped.width)
        assertEquals(10, cropped.height)
        cropped.recycle()
        src.recycle()
    }

    /**
     * 像素方向使用方形 fixture：避免 Robolectric native graphics 在非方形
     * Canvas 矩阵绘制上的边界采样差异；非方形尺寸交换由独立测试覆盖。
     */
    private fun directionalSource(): Bitmap =
        Bitmap.createBitmap(3, 3, Bitmap.Config.ARGB_8888).apply {
            val colors = listOf(
                Color.RED, Color.GREEN, Color.BLUE,
                Color.YELLOW, Color.CYAN, Color.MAGENTA,
                Color.WHITE, Color.DKGRAY, Color.LTGRAY,
            )
            colors.forEachIndexed { index, color -> setPixel(index % 3, index / 3, color) }
        }

    private fun assertPixels(bitmap: Bitmap, expected: List<Int>) {
        assertEquals(bitmap.width * bitmap.height, expected.size)
        val actual = expected.indices.map { index ->
            bitmap.getPixel(index % bitmap.width, index / bitmap.width)
        }
        assertEquals("像素方向（按行展开）", expected, actual)
    }
}
