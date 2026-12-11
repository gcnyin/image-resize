package com.gcnyin.imagetool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CropAspectRatioTest {

    @Test
    fun simplifyRatio_reducesToCoprimeUnits() {
        assertEquals(16 to 9, CropMath.simplifyRatio(1920, 1080))
        assertEquals(9 to 16, CropMath.simplifyRatio(1080, 1920))
        assertEquals(4 to 3, CropMath.simplifyRatio(4000, 3000))
        assertEquals(1 to 1, CropMath.simplifyRatio(333, 333))
    }

    @Test
    fun ratioUnits_freeIsUnconstrainedAndOriginalTracksWorkingImage() {
        assertNull(CropAspectRatio.FREE.ratioUnits(4000, 3000))
        assertEquals(4 to 3, CropAspectRatio.ORIGINAL.ratioUnits(4000, 3000))
        assertEquals(3 to 4, CropAspectRatio.ORIGINAL.ratioUnits(3000, 4000))
        assertEquals(16 to 9, CropAspectRatio.RATIO_16_9.ratioUnits(123, 456))
    }

    @Test
    fun centeredNorm_freeAndOriginalCoverFullImage() {
        val expected = CropRect(0f, 0f, 1f, 1f)
        assertEquals(expected, CropMath.centeredNorm(CropAspectRatio.FREE, 1919, 1080))
        assertEquals(expected, CropMath.centeredNorm(CropAspectRatio.ORIGINAL, 1919, 1080))
    }

    @Test
    fun centeredNorm_usesLargestExactIntegerPixelsAndCentersIt() {
        assertEquals(
            CropRect(0.25f, 0f, 0.75f, 1f),
            CropMath.centeredNorm(CropAspectRatio.SQUARE, 400, 200),
        )
        // 1000×1000 内最大的 16:9 整数矩形是 992×558，居中后上边距 221px。
        assertEquals(
            CropRect(0.004f, 0.221f, 0.996f, 0.779f),
            CropMath.centeredNorm(CropAspectRatio.RATIO_16_9, 1000, 1000),
        )
        assertEquals(
            CropRect(0.221f, 0.004f, 0.779f, 0.996f),
            CropMath.centeredNorm(CropAspectRatio.RATIO_9_16, 1000, 1000),
        )
    }

    @Test
    fun centeredNorm_matchingRatioNaturallyCoversFullImage() {
        assertEquals(
            CropRect(0f, 0f, 1f, 1f),
            CropMath.centeredNorm(CropAspectRatio.RATIO_4_3, 4000, 3000),
        )
        assertEquals(
            CropRect(0.21875f, 0f, 0.78125f, 1f),
            CropMath.centeredNorm(CropAspectRatio.RATIO_3_4, 4000, 3000),
        )
    }

    @Test
    fun constrainedRect_16by9DoesNotRoundHeightIndependently() {
        val selection = PixelCropRect(100, 50, 2100, 1550)
        val fitted = CropMath.constrainedRect(
            CropAspectRatio.RATIO_16_9,
            4000,
            3000,
            selection,
        )
        // 2000×1500 若独立四舍五入会得到 2000×1500；正确结果是 2000×1125。
        assertEquals(PixelCropRect(100, 237, 2100, 1362), fitted)
        assertEquals(16 * 125, fitted.width)
        assertEquals(9 * 125, fitted.height)
    }

    @Test
    fun constrainedRect_portraitAndOtherRatiosStayExact() {
        val selection = PixelCropRect(0, 0, 2000, 1500)
        val portrait = CropMath.constrainedRect(
            CropAspectRatio.RATIO_9_16,
            4000,
            3000,
            selection,
        )
        assertEquals(PixelCropRect(581, 6, 1418, 1494), portrait)
        assertEquals(9 * 93, portrait.width)
        assertEquals(16 * 93, portrait.height)

        val fourByThree = CropMath.constrainedRect(
            CropAspectRatio.RATIO_4_3,
            4000,
            3000,
            PixelCropRect(0, 0, 1919, 1080),
        )
        assertEquals(PixelCropRect(239, 0, 1679, 1080), fourByThree)
    }

    @Test
    fun constrainedRect_tooSmallForOneUnitFallsBackToSelection() {
        val selection = PixelCropRect(5, 5, 20, 15)
        assertEquals(
            selection,
            CropMath.constrainedRect(CropAspectRatio.RATIO_16_9, 100, 100, selection),
        )
    }

    @Test
    fun constrainedRect_freeKeepsSelectionAndOriginalFitsFullImage() {
        val selection = PixelCropRect(10, 20, 110, 220)
        assertEquals(
            selection,
            CropMath.constrainedRect(CropAspectRatio.FREE, 300, 400, selection),
        )
        assertEquals(
            PixelCropRect(0, 0, 300, 400),
            CropMath.constrainedRect(
                CropAspectRatio.ORIGINAL,
                300,
                400,
                PixelCropRect(0, 0, 300, 400),
            ),
        )
    }

    @Test
    fun pixelSelection_keepsLegacyRoundingRules() {
        assertEquals(
            PixelCropRect(200, 120, 1800, 1080),
            CropMath.pixelSelection(CropRect(0.1f, 0.1f, 0.9f, 0.9f), 2000, 1200),
        )
    }

    @Test
    fun resizeFromAnchor_keepsRatioWhileDraggingTowardEitherDirection() {
        val downRight = CropMath.resizeFromAnchor(
            CropPoint(0f, 0f),
            CropPoint(1f, 0.4f),
            normalizedAspect = 1f,
        )
        assertCropRect(CropRect(0f, 0f, 0.4f, 0.4f), downRight)

        val upLeft = CropMath.resizeFromAnchor(
            CropPoint(1f, 1f),
            CropPoint(0.2f, 0.1f),
            normalizedAspect = 0.5f,
        )
        assertCropRect(CropRect(0.55f, 0.1f, 1f, 1f), upLeft)
    }

    @Test
    fun resizeFromAnchor_minimumSizeNeverCrossesImageBoundary() {
        val bottomRight = CropMath.resizeFromAnchor(
            CropPoint(0.95f, 0.95f),
            CropPoint(1f, 1f),
            normalizedAspect = 1f,
            minWidth = 0.5f,
            minHeight = 0.5f,
        )
        assertEquals(CropRect(0.95f, 0.95f, 1f, 1f), bottomRight)

        val bottomLeft = CropMath.resizeFromAnchor(
            CropPoint(0.05f, 0.95f),
            CropPoint(0f, 1f),
            normalizedAspect = 1f,
            minWidth = 0.5f,
            minHeight = 0.5f,
        )
        assertEquals(CropRect(0f, 0.95f, 0.05f, 1f), bottomLeft)
    }

    private fun assertCropRect(expected: CropRect, actual: CropRect) {
        assertEquals(expected.left, actual.left, 0.000001f)
        assertEquals(expected.top, actual.top, 0.000001f)
        assertEquals(expected.right, actual.right, 0.000001f)
        assertEquals(expected.bottom, actual.bottom, 0.000001f)
    }
}
