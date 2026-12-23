package com.gcnyin.imagetool

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 深浅主题语义色回归：纸面（日光）与夜拍的画布 token 必须不同；
 * 正文、次级 / 提示文字、工作台与 CTA 相对各自背景的对比度满足 WCAG AA。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeColorsTest {

    private fun app(): Context = RuntimeEnvironment.getApplication()

    private fun color(context: Context, @ColorRes id: Int): Int =
        ContextCompat.getColor(context, id)

    private fun luminance(argb: Int): Double {
        fun channel(value: Int): Double {
            val c = value / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(Color.red(argb)) +
            0.7152 * channel(Color.green(argb)) +
            0.0722 * channel(Color.blue(argb))
    }

    private fun contrast(foreground: Int, background: Int): Double {
        val a = luminance(foreground)
        val b = luminance(background)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    private fun assertSheetTokensReadable(ctx: Context) {
        val sheetTop = color(ctx, R.color.sheet_top)
        val sheetBottom = color(ctx, R.color.sheet_bottom)
        val ink = color(ctx, R.color.sheet_ink)
        assertTrue("工作台主文字对比度不足", contrast(ink, sheetTop) >= 7.0)
        assertTrue("工作台主文字对比度不足", contrast(ink, sheetBottom) >= 7.0)
        assertTrue(
            "工作台次级文字对比度不足",
            contrast(color(ctx, R.color.sheet_muted), sheetTop) >= 4.5,
        )
        assertTrue(
            "工作台次级文字对比度不足",
            contrast(color(ctx, R.color.sheet_muted), sheetBottom) >= 4.5,
        )
        assertTrue(
            "工作台辅助文字对比度不足",
            contrast(color(ctx, R.color.sheet_faint), sheetTop) >= 4.5,
        )
        assertTrue(
            "工作台辅助文字对比度不足",
            contrast(color(ctx, R.color.sheet_faint), sheetBottom) >= 4.5,
        )
        assertTrue(
            "选中比例文字对比度不足",
            contrast(color(ctx, R.color.sheet_selected_ink), color(ctx, R.color.sheet_selected_bg)) >= 7.0,
        )
        assertTrue(
            "青柠 CTA 文字对比度不足",
            contrast(color(ctx, R.color.on_signal), color(ctx, R.color.signal)) >= 4.5,
        )
    }

    private fun assertSheetTokensIdenticalBetweenThemes(ctx: Context) {
        assertEquals(Color.parseColor("#171C1D"), color(ctx, R.color.sheet_top))
        assertEquals(Color.parseColor("#0B0E0F"), color(ctx, R.color.sheet_bottom))
        assertEquals(Color.parseColor("#06090A"), color(ctx, R.color.rail_bg))
        assertEquals(Color.parseColor("#F1F2EA"), color(ctx, R.color.sheet_ink))
        assertEquals(Color.parseColor("#F1F2EA"), color(ctx, R.color.sheet_selected_bg))
        assertEquals(Color.parseColor("#0C1011"), color(ctx, R.color.sheet_selected_ink))
        assertEquals(Color.parseColor("#D7FF52"), color(ctx, R.color.signal))
        assertEquals(Color.parseColor("#111500"), color(ctx, R.color.on_signal))
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun lightPalette_isPaperAndReadable() {
        val ctx = app()
        val canvas = color(ctx, R.color.canvas_bg)
        assertTrue("日光画布应为暖亮纸色", luminance(canvas) > 0.7)
        assertTrue("日光正文对比度不足", contrast(color(ctx, R.color.text_primary), canvas) >= 7.0)
        assertTrue("日光次级文字对比度不足", contrast(color(ctx, R.color.text_secondary), canvas) >= 4.5)
        assertTrue("日光提示文字对比度不足", contrast(color(ctx, R.color.text_faint), canvas) >= 4.5)
        assertTrue(
            "日光强调文字对比度不足",
            contrast(color(ctx, R.color.empty_accent), canvas) >= 4.5,
        )
        assertTrue(
            "日光品牌块对比度不足",
            contrast(color(ctx, R.color.brand_tile_ink), color(ctx, R.color.brand_tile_bg)) >= 4.5,
        )
        assertTrue(
            "保存胶囊文字对比度不足",
            contrast(color(ctx, R.color.save_ink), color(ctx, R.color.save_bg)) >= 4.5,
        )
        assertSheetTokensReadable(ctx)
        assertSheetTokensIdenticalBetweenThemes(ctx)
    }

    @Test
    @Config(qualifiers = "+night")
    fun darkPalette_isInkAndReadable() {
        val ctx = app()
        val canvas = color(ctx, R.color.canvas_bg)
        assertTrue("夜拍画布应为深墨色", luminance(canvas) < 0.05)
        assertTrue("夜拍正文对比度不足", contrast(color(ctx, R.color.text_primary), canvas) >= 7.0)
        assertTrue("夜拍次级文字对比度不足", contrast(color(ctx, R.color.text_secondary), canvas) >= 4.5)
        assertTrue("夜拍提示文字对比度不足", contrast(color(ctx, R.color.text_faint), canvas) >= 4.5)
        assertTrue(
            "夜拍强调文字对比度不足",
            contrast(color(ctx, R.color.empty_accent), canvas) >= 4.5,
        )
        assertTrue(
            "夜拍品牌块对比度不足",
            contrast(color(ctx, R.color.brand_tile_ink), color(ctx, R.color.brand_tile_bg)) >= 4.5,
        )
        assertTrue(
            "保存胶囊文字对比度不足",
            contrast(color(ctx, R.color.save_ink), color(ctx, R.color.save_bg)) >= 4.5,
        )
        assertSheetTokensReadable(ctx)
        assertSheetTokensIdenticalBetweenThemes(ctx)
    }

    @Test
    @Config(qualifiers = "+notnight")
    fun lightLayout_usesPaperPalette() {
        val ctx = ContextThemeWrapper(app(), R.style.Theme_ImageTool)
        val root = LayoutInflater.from(ctx).inflate(R.layout.activity_main, null)

        assertEquals(color(ctx, R.color.canvas_bg), (root.background as ColorDrawable).color)
        assertEquals(
            color(ctx, R.color.text_primary),
            root.findViewById<TextView>(R.id.tvEmptyTitle).currentTextColor,
        )
        assertEquals(
            color(ctx, R.color.empty_accent),
            root.findViewById<TextView>(R.id.tvEmptyKicker).currentTextColor,
        )
        assertEquals(
            color(ctx, R.color.text_secondary),
            root.findViewById<TextView>(R.id.tvEmptySubtitle).currentTextColor,
        )
        val panel = root.findViewById<View>(R.id.panel)
        assertTrue("工作台应使用渐变形状背景", panel.background is GradientDrawable)
        assertTrue("浅色模式状态栏应使用深色图标", lightStatusBarIcons(ctx))
        assertFalse("导航栏始终压在深色工作台上，应使用浅色图标", lightNavigationBarIcons(ctx))
    }

    @Test
    @Config(qualifiers = "+night")
    fun darkLayout_usesInkPalette() {
        val ctx = ContextThemeWrapper(app(), R.style.Theme_ImageTool)
        val root = LayoutInflater.from(ctx).inflate(R.layout.activity_main, null)

        assertEquals(color(ctx, R.color.canvas_bg), (root.background as ColorDrawable).color)
        assertEquals(
            color(ctx, R.color.text_primary),
            root.findViewById<TextView>(R.id.tvEmptyTitle).currentTextColor,
        )
        assertEquals(
            color(ctx, R.color.empty_accent),
            root.findViewById<TextView>(R.id.tvEmptyKicker).currentTextColor,
        )
        assertEquals(
            color(ctx, R.color.text_secondary),
            root.findViewById<TextView>(R.id.tvEmptySubtitle).currentTextColor,
        )
        val panel = root.findViewById<View>(R.id.panel)
        assertTrue("工作台应使用渐变形状背景", panel.background is GradientDrawable)
        assertFalse("夜拍状态栏应使用浅色图标", lightStatusBarIcons(ctx))
        assertFalse("导航栏始终应使用浅色图标", lightNavigationBarIcons(ctx))
    }

    private fun lightStatusBarIcons(context: Context): Boolean = themeBoolean(
        context,
        android.R.attr.windowLightStatusBar,
    )

    private fun lightNavigationBarIcons(context: Context): Boolean = themeBoolean(
        context,
        android.R.attr.windowLightNavigationBar,
    )

    private fun themeBoolean(context: Context, attr: Int): Boolean {
        val values = context.theme.obtainStyledAttributes(intArrayOf(attr))
        return try {
            values.getBoolean(0, false)
        } finally {
            values.recycle()
        }
    }
}
