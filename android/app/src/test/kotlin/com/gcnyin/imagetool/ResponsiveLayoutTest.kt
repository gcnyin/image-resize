package com.gcnyin.imagetool

import android.view.ViewGroup
import android.widget.LinearLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 响应式布局回归：
 * 竖屏走底部悬浮面板，横屏窄高改右侧工具栏，宽屏底部面板限宽 720dp 内容。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResponsiveLayoutTest {

    private fun setup(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun editorArea(activity: MainActivity): LinearLayout =
        activity.findViewById<android.view.View>(R.id.canvasHost).parent as LinearLayout

    @Test
    @Config(qualifiers = "w393dp-h852dp-xxhdpi")
    fun portrait_usesBottomPanel() {
        val activity = setup()
        assertEquals(LinearLayout.VERTICAL, editorArea(activity).orientation)
        val lp = activity.findViewById<android.view.View>(R.id.panelHost)
            .layoutParams as LinearLayout.LayoutParams
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.width)
        assertEquals(0f, lp.weight)
    }

    @Test
    @Config(qualifiers = "w852dp-h393dp-land-xhdpi")
    fun landscape_usesSidePanel() {
        val activity = setup()
        assertEquals(LinearLayout.HORIZONTAL, editorArea(activity).orientation)
        val panelHost = activity.findViewById<android.view.View>(R.id.panelHost)
        val lp = panelHost.layoutParams as LinearLayout.LayoutParams
        assertEquals(
            activity.resources.getDimensionPixelSize(R.dimen.panel_side_width),
            lp.width,
        )
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, lp.height)
        val canvasLp = activity.findViewById<android.view.View>(R.id.canvasHost)
            .layoutParams as LinearLayout.LayoutParams
        assertEquals(1f, canvasLp.weight)
        assertTrue("横屏时画布应吃掉剩余宽度", canvasLp.width == 0)
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-mdpi")
    fun wideScreen_capsBottomPanelWidth() {
        val activity = setup()
        assertEquals(LinearLayout.VERTICAL, editorArea(activity).orientation)
        val lp = activity.findViewById<android.view.View>(R.id.panelHost)
            .layoutParams as LinearLayout.LayoutParams
        assertEquals(
            activity.resources.getDimensionPixelSize(R.dimen.panel_max_width),
            lp.width,
        )
    }
}
