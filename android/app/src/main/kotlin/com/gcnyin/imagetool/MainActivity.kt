package com.gcnyin.imagetool

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.gcnyin.imagetool.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    companion object {
        /** 缩放滑杆行程为 0–100（50% 位于正中央），但有效百分比不低于 10%，拖过头钳回下限。 */
        internal const val MIN_RESIZE_PERCENT = 10

        /** 短操作（如旋转、剪裁）通常几十毫秒内完成，延迟后再置灰控件避免整块面板闪烁。 */
        internal const val BUSY_UI_DELAY_MS = 200L
        private const val FEEDBACK_DURATION_MS = 4200L
        private const val FEEDBACK_ERROR_DURATION_MS = 6000L
    }

    internal enum class FeedbackKind { INFO, SUCCESS, ERROR }

    private lateinit var binding: ActivityMainBinding

    /** 当前编辑中的位图（加载 → 剪裁/缩放循环替换）。 */
    private var current: Bitmap? = null

    /** 本次加载的源图片信息；供格式标签与编码参数使用，不参与画布坐标。 */
    private var source: LoadedImage? = null

    /** 最后一次成功加载的文件名；失败加载不会覆盖旧值。 */
    private var currentDisplayName: String = ""

    private var busy = false
    private var visualBusy = false
    private var busyUiJob: Job? = null
    private var feedbackJob: Job? = null

    /** 面板宿主的基础留白（不含系统栏 inset），随竖屏底部 / 横屏右侧布局切换。 */
    private var panelHostBasePadding = intArrayOf(0, 0, 0, 0)
    private var sidePanel = false
    private var navBottomInset = 0
    private var compactEmpty = false
    private var emptyBottomPaddingPx = 0

    /** 当前剪裁比例；加载新图和「全图」时复位为自由。 */
    private var selectedRatio = CropAspectRatio.FREE

    /** 相对本次加载方向的累计旋转角度，供旋转摘要显示。 */
    private var rotationDegrees = 0

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) loadImage(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupEmptyDecor()
        styleEmptyTitle()
        applySystemBarChrome()
        applyResponsiveLayout()
        applySystemBarInsets()

        binding.btnPick.setOnClickListener { if (!busy) pickImage.launch("image/*") }
        binding.fileHeader.setOnClickListener { if (!busy) pickImage.launch("image/*") }
        binding.btnSave.setOnClickListener { save() }
        binding.btnApplyCrop.setOnClickListener { applyCrop() }
        binding.btnApplyResize.setOnClickListener { applyResize() }
        binding.btnFull.setOnClickListener { resetCropToFull() }
        binding.btnRotateLeft.setOnClickListener { applyRotate(clockwise = false) }
        binding.btnRotateRight.setOnClickListener { applyRotate(clockwise = true) }
        binding.btnRatioFree.setOnClickListener { selectAspectRatio(CropAspectRatio.FREE) }
        binding.btnRatioOriginal.setOnClickListener { selectAspectRatio(CropAspectRatio.ORIGINAL) }
        binding.btnRatioSquare.setOnClickListener { selectAspectRatio(CropAspectRatio.SQUARE) }
        binding.btnRatio43.setOnClickListener { selectAspectRatio(CropAspectRatio.RATIO_4_3) }
        binding.btnRatio34.setOnClickListener { selectAspectRatio(CropAspectRatio.RATIO_3_4) }
        binding.btnRatio169.setOnClickListener { selectAspectRatio(CropAspectRatio.RATIO_16_9) }
        binding.btnRatio916.setOnClickListener { selectAspectRatio(CropAspectRatio.RATIO_9_16) }
        binding.btn25.setOnClickListener { setPercent(25) }
        binding.btn50.setOnClickListener { setPercent(50) }
        binding.btn75.setOnClickListener { setPercent(75) }
        binding.modeGroup.setOnCheckedChangeListener { _, _ -> updateModeUi() }
        binding.seekPercent.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (progress < MIN_RESIZE_PERCENT) {
                    seekBar.progress = MIN_RESIZE_PERCENT
                    return
                }
                updateInfo()
                syncControlsEnabled()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })

        // 照片与覆盖层有各自的父布局，所有布局变化后都重新换算一次坐标。
        binding.ivImage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncImageRect() }
        binding.photoFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            binding.photoFrame.post { syncImageRect() }
        }
        binding.canvasHost.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePhotoFrameSize()
            binding.photoFrame.post { syncImageRect() }
        }
        binding.panelHost.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateFeedbackToastPosition()
        }
        binding.cropOverlay.onCropChanged = {
            updateInfo()
            syncControlsEnabled()
        }

        updateAspectRatioUi()
        updateModeUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyResponsiveLayout()
        updateModeUi()
    }

    // ---------------------------------------------------------------- 视觉初始化

    private fun setupEmptyDecor() {
        val heroRadius = resources.getDimension(R.dimen.photo_hero_corner_radius)
        binding.ivHeroPhoto.cornerRadiusPx = heroRadius

        binding.miniPhotoFrame.outlineProvider = roundOutline(dp(15f))
        binding.miniPhotoFrame.clipToOutline = true
        binding.ivMiniPhoto.cornerRadiusPx = dp(11f)

        val paperTheme = !isNightMode()
        val textureAlpha = if (paperTheme) 72 else 14
        val tileDp = if (paperTheme) 240f else 120f
        // empty_texture.png 在 default 是纸纤维、night 是颗粒；仅在空态展示，不影响用户图片。
        binding.emptyContent.background = TiledTextureDrawable(
            context = this,
            textureRes = R.drawable.empty_texture,
            tileDp = tileDp,
            alpha = textureAlpha.coerceIn(0, 255),
        )
    }

    private fun styleEmptyTitle() {
        val title = getString(R.string.empty_title)
        val highlight = getString(R.string.empty_title_highlight)
        val index = title.indexOf(highlight)
        if (index < 0) {
            binding.tvEmptyTitle.text = title
            return
        }
        val accent = ContextCompat.getColor(this, R.color.empty_accent)
        val spanned = SpannableString(title).apply {
            setSpan(
                ForegroundColorSpan(accent),
                index,
                index + highlight.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        binding.tvEmptyTitle.text = spanned
    }

    private fun roundOutline(radius: Float) = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            if (radius <= 0f) {
                outline.setRect(0, 0, view.width, view.height)
            } else {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun applySystemBarChrome() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // 状态栏在纸面用深色图标、夜拍用浅色；导航栏始终压在工作台/深色底上，保持浅色图标。
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isNightMode()
            isAppearanceLightNavigationBars = false
        }
        window.isNavigationBarContrastEnforced = false
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
    }

    // ---------------------------------------------------------------- 响应式与 Insets

    /**
     * 响应式布局：
     * - 竖屏 / 宽屏：底部工作台，宽屏限宽 744dp 居中；
     * - 横屏手机（高度 < 600dp 且宽 ≥ 480dp）：右侧 330dp 工具栏。
     * 只有一套布局，旋转时在这里调整 editorArea 的方向与权重，不重建 Activity。
     */
    private fun applyResponsiveLayout() {
        val config = resources.configuration
        sidePanel = config.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            config.screenHeightDp < 600 && config.screenWidthDp >= 480

        binding.editorArea.orientation =
            if (sidePanel) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL

        val sideMargin = resources.getDimensionPixelSize(R.dimen.panel_side_margin)
        val sideWidth = resources.getDimensionPixelSize(R.dimen.panel_side_width)
        val maxWidth = resources.getDimensionPixelSize(R.dimen.panel_max_width)
        val screenWidthPx = config.screenWidthDp * resources.displayMetrics.density

        val canvasLp = binding.canvasHost.layoutParams as LinearLayout.LayoutParams
        val panelLp = binding.panelHost.layoutParams as LinearLayout.LayoutParams
        val panelContentLp = binding.panel.layoutParams as FrameLayout.LayoutParams
        if (sidePanel) {
            canvasLp.width = 0
            canvasLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            canvasLp.weight = 1f
            panelLp.width = sideWidth
            panelLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            panelLp.weight = 0f
            panelLp.gravity = Gravity.NO_GRAVITY
            panelContentLp.gravity = Gravity.CENTER_VERTICAL
            panelHostBasePadding = intArrayOf(sideMargin, sideMargin, sideMargin, sideMargin)
        } else {
            canvasLp.width = ViewGroup.LayoutParams.MATCH_PARENT
            canvasLp.height = 0
            canvasLp.weight = 1f
            panelLp.width =
                if (screenWidthPx > maxWidth) maxWidth else ViewGroup.LayoutParams.MATCH_PARENT
            panelLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            panelLp.weight = 0f
            panelLp.gravity = Gravity.CENTER_HORIZONTAL
            panelContentLp.gravity = Gravity.TOP
            panelHostBasePadding = intArrayOf(0, 0, 0, 0)
        }
        binding.canvasHost.layoutParams = canvasLp
        binding.panelHost.layoutParams = panelLp
        binding.panel.layoutParams = panelContentLp
        binding.ratioRail.requestLayout()
        binding.panelHost.setPadding(
            panelHostBasePadding[0],
            panelHostBasePadding[1],
            panelHostBasePadding[2],
            panelHostBasePadding[3],
        )
        binding.panel.setPadding(0, 0, 0, resources.getDimensionPixelSize(R.dimen.sheet_bottom_padding))
        applyEmptyResponsiveLayout(config)
        applyPanelSurface()
        ViewCompat.requestApplyInsets(binding.root)
    }

    /** 320dp 宽屏等比缩小空态示例拼贴；矮屏收紧留白，仍保持唯一主按钮可达。 */
    private fun applyEmptyResponsiveLayout(config: Configuration) {
        compactEmpty = config.screenHeightDp < 700
        emptyBottomPaddingPx = if (compactEmpty) {
            dp(12f).roundToInt()
        } else {
            resources.getDimensionPixelSize(R.dimen.empty_bottom_padding)
        }

        val referenceWidth = resources.getDimension(R.dimen.photo_max_width)
        val availableWidth = config.screenWidthDp * resources.displayMetrics.density -
            2f * resources.getDimensionPixelSize(R.dimen.empty_horizontal_padding)
        val widthScale = (availableWidth / referenceWidth).coerceIn(0.5f, 1f)
        val heightScale = if (compactEmpty) 0.85f else 1f
        val scale = minOf(widthScale, heightScale)
        val heroHeight = resources.getDimension(R.dimen.empty_hero_height)
        binding.emptyHero.scaleX = scale
        binding.emptyHero.scaleY = scale
        binding.emptyHero.pivotX = referenceWidth / 2f
        binding.emptyHero.pivotY = 0f
        val containerLp = binding.emptyHeroContainer.layoutParams
        val scaledHeight = (heroHeight * scale).roundToInt()
        if (containerLp.height != scaledHeight) {
            containerLp.height = scaledHeight
            binding.emptyHeroContainer.layoutParams = containerLp
        }

        val topSpacerLp = binding.emptyTopSpacer.layoutParams
        val topSpacerHeight = if (compactEmpty) dp(12f).roundToInt() else dp(32f).roundToInt()
        if (topSpacerLp.height != topSpacerHeight) {
            topSpacerLp.height = topSpacerHeight
            binding.emptyTopSpacer.layoutParams = topSpacerLp
        }
        val pickLp = binding.btnPick.layoutParams as LinearLayout.LayoutParams
        val pickTopMargin = if (compactEmpty) dp(12f).roundToInt() else dp(20f).roundToInt()
        if (pickLp.topMargin != pickTopMargin) {
            pickLp.topMargin = pickTopMargin
            binding.btnPick.layoutParams = pickLp
        }
        val formatLp = binding.tvEmptyFormats.layoutParams as LinearLayout.LayoutParams
        val formatTopMargin = if (compactEmpty) dp(8f).roundToInt() else dp(12f).roundToInt()
        if (formatLp.topMargin != formatTopMargin) {
            formatLp.topMargin = formatTopMargin
            binding.tvEmptyFormats.layoutParams = formatLp
        }
    }

    /** 底部工作台仅顶部 30dp 圆角；横屏侧栏四角 30dp。轮廓与背景形状保持一致。 */
    private fun applyPanelSurface() {
        binding.panel.setBackgroundResource(
            if (sidePanel) R.drawable.bg_sheet_side else R.drawable.bg_sheet,
        )
        val radius = resources.getDimension(R.dimen.panel_corner_radius)
        binding.panel.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (view.width <= 0 || view.height <= 0) return
                if (sidePanel) {
                    outline.setRoundRect(0, 0, view.width, view.height, radius)
                } else {
                    val path = Path().apply {
                        addRoundRect(
                            RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()),
                            floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f),
                            Path.Direction.CW,
                        )
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        outline.setPath(path)
                    } else {
                        // API 29 没有 Outline.setPath；背景形状本身已裁出顶部圆角。
                        outline.setRoundRect(0, 0, view.width, view.height, radius)
                    }
                }
            }
        }
        // API 29 底部工作台没有 Outline.setPath，背景形状负责顶部圆角；此时不额外裁切内容。
        binding.panel.clipToOutline =
            sidePanel || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
    }

    private fun applySystemBarInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val sheetBottomPadding = resources.getDimensionPixelSize(R.dimen.sheet_bottom_padding)
        val emptyHorizontalPadding = resources.getDimensionPixelSize(R.dimen.empty_horizontal_padding)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            navBottomInset = bars.bottom
            // 画布避开状态栏 / 左右刘海；底部不放系统栏留白，让工作台背景铺到屏幕最底。
            view.setPadding(bars.left, bars.top, bars.right, 0)
            val hostBottom = panelHostBasePadding[3] + if (sidePanel) bars.bottom else 0
            binding.panelHost.setPadding(
                panelHostBasePadding[0],
                panelHostBasePadding[1],
                panelHostBasePadding[2],
                hostBottom,
            )
            binding.panel.setPadding(
                0,
                0,
                0,
                sheetBottomPadding + if (sidePanel) 0 else bars.bottom,
            )
            binding.emptyInner.setPadding(
                emptyHorizontalPadding,
                0,
                emptyHorizontalPadding,
                emptyBottomPaddingPx + bars.bottom,
            )
            binding.root.post { updateFeedbackToastPosition() }
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    // ---------------------------------------------------------------- 加载

    private fun loadImage(uri: Uri) {
        if (busy) return
        beginBusy(showLoadingInfo = true)
        lifecycleScope.launch {
            try {
                val displayName = withContext(Dispatchers.IO) { queryDisplayName(uri) }
                val img = withContext(Dispatchers.Default) {
                    ImageLoader.load(applicationContext, uri)
                }
                applyLoadedImage(img, displayName)
            } catch (t: Throwable) {
                showFeedback(
                    getString(R.string.load_failed, t.message.orEmpty()),
                    FeedbackKind.ERROR,
                )
            } finally {
                endBusy()
                updateModeUi()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index < 0) null else cursor.getString(index)?.trim()?.takeIf { it.isNotEmpty() }
            }
    }.getOrNull()

    internal fun applyLoadedImage(img: LoadedImage, displayName: String? = null) {
        source = img
        currentDisplayName = displayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: getString(R.string.file_unknown)
        selectedRatio = CropAspectRatio.FREE
        rotationDegrees = 0
        binding.seekPercent.progress = 100
        replaceBitmap(img.bitmap)
        binding.cropOverlay.resetToFull()
        updateAspectRatioUi()
        updateModeUi()
        binding.photoFrame.post {
            updatePhotoFrameSize()
            syncImageRect()
        }
    }

    // ---------------------------------------------------------------- 剪裁 / 缩放 / 旋转

    private fun applyCrop() {
        if (busy) return
        val bmp = current ?: return
        if (isCropSelectionFull()) {
            showFeedback(getString(R.string.crop_no_change))
            return
        }
        val norm = binding.cropOverlay.cropRectNorm()
        runImageOp(getString(R.string.mode_crop)) {
            ImageOps.crop(bmp, norm, selectedRatio)
        }
    }

    private fun applyResize() {
        if (busy) return
        val bmp = current ?: return
        val percent = binding.seekPercent.progress
        if (percent >= 100) {
            showFeedback(getString(R.string.resize_no_change))
            return
        }
        runImageOp(getString(R.string.mode_resize)) {
            ImageOps.scaleByPercent(bmp, percent)
        }
    }

    private fun applyRotate(clockwise: Boolean) {
        if (busy) return
        val bmp = current ?: return
        runImageOp(
            name = getString(R.string.mode_rotate),
            onApplied = {
                rotationDegrees = normalizeRotation(
                    rotationDegrees + if (clockwise) 90 else -90,
                )
            },
            successMessage = {
                getString(if (clockwise) R.string.rotated_right else R.string.rotated_left)
            },
        ) {
            ImageOps.rotate(bmp, clockwise)
        }
    }

    private fun normalizeRotation(value: Int): Int = ((value % 360) + 360) % 360

    private fun runImageOp(
        name: String,
        onApplied: () -> Unit = {},
        successMessage: (Bitmap) -> String = { next ->
            getString(R.string.operation_done, name, next.width, next.height)
        },
        op: (Bitmap) -> Bitmap,
    ) {
        val bmp = current ?: return
        if (busy) return
        beginBusy()
        lifecycleScope.launch {
            try {
                val next = withContext(Dispatchers.Default) { op(bmp) }
                onApplied()
                replaceBitmap(next)
                binding.cropOverlay.recenterToAspect()
                binding.photoFrame.post {
                    updatePhotoFrameSize()
                    syncImageRect()
                    updateInfo()
                    syncControlsEnabled()
                }
                showFeedback(successMessage(next), FeedbackKind.SUCCESS)
            } catch (t: Throwable) {
                showFeedback(
                    getString(R.string.operation_failed, name, t.message.orEmpty()),
                    FeedbackKind.ERROR,
                )
            } finally {
                endBusy()
                updateModeUi()
            }
        }
    }

    // ---------------------------------------------------------------- 保存

    private fun save() {
        val bmp = current ?: return
        val img = source ?: return
        if (busy) return
        beginBusy()
        lifecycleScope.launch {
            try {
                // 恒定压缩率编码：与源图保持相同的每像素字节
                val enc = withContext(Dispatchers.Default) {
                    ImageEncoder.encode(
                        bmp,
                        img.format,
                        img.sourceFileBytes,
                        img.sourceWidth.toLong() * img.sourceHeight,
                        img.webpLossless,
                    )
                }
                val path = withContext(Dispatchers.IO) {
                    ImageSaver.save(applicationContext, enc.bytes, enc.mime)
                }
                val kb = (enc.bytes.size + 1023) / 1024
                showFeedback(
                    getString(R.string.saved_to_gallery, kb),
                    FeedbackKind.SUCCESS,
                    detail = path,
                )
            } catch (t: Throwable) {
                showFeedback(
                    getString(R.string.save_failed, t.message.orEmpty()),
                    FeedbackKind.ERROR,
                )
            } finally {
                endBusy()
            }
        }
    }

    // ---------------------------------------------------------------- UI 状态

    private fun replaceBitmap(next: Bitmap) {
        val old = current
        current = next
        binding.ivImage.setImageBitmap(next)
        if (old != null && old !== next && !old.isRecycled) old.recycle()
        updatePhotoFrameSize()
        binding.photoFrame.post {
            updatePhotoFrameSize()
            syncImageRect()
        }
    }

    /** 真实照片始终为直角矩形：预览必须与输出像素图一致，任何模式都不做圆角裁切。 */
    private fun applyPhotoSquareCorners() {
        binding.photoFrame.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRect(0, 0, view.width, view.height)
            }
        }
        binding.photoFrame.clipToOutline = false
        binding.photoFrame.cornerRadiusPx = 0f
        binding.photoFrame.invalidateOutline()
    }

    /** 居中放置真实显示矩形（不超出 316×384dp），照片本身始终等比完整显示。 */
    private fun updatePhotoFrameSize() {
        val bmp = current ?: return
        val canvasW = binding.canvasHost.width
        val canvasH = binding.canvasHost.height
        if (canvasW <= 0 || canvasH <= 0) return
        val hPad = resources.getDimensionPixelSize(R.dimen.photo_horizontal_padding)
        val vPad = resources.getDimensionPixelSize(R.dimen.photo_vertical_padding)
        val maxW = resources.getDimensionPixelSize(R.dimen.photo_max_width)
        val maxH = resources.getDimensionPixelSize(R.dimen.photo_max_height)
        val availW = minOf((canvasW - 2 * hPad).coerceAtLeast(1), maxW)
        val availH = minOf((canvasH - 2 * vPad).coerceAtLeast(1), maxH)
        val scale = minOf(availW.toFloat() / bmp.width, availH.toFloat() / bmp.height)
        val width = maxOf(1, (bmp.width * scale).roundToInt())
        val height = maxOf(1, (bmp.height * scale).roundToInt())
        val lp = binding.photoFrame.layoutParams as FrameLayout.LayoutParams
        if (lp.width != width || lp.height != height) {
            lp.width = width
            lp.height = height
            lp.gravity = Gravity.CENTER
            binding.photoFrame.layoutParams = lp
        }
    }

    /**
     * 换算真实绘制矩形：由 ImageView.getImageMatrix() 求本地坐标，再用 getLocationInWindow
     * 的原点差映射到 cropOverlay（铺满 canvasHost）。不假定两个 View 同父节点。
     */
    private fun syncImageRect() {
        val bmp = current
        if (bmp == null) {
            binding.cropOverlay.setImageRect(null)
            return
        }
        val iv = binding.ivImage
        val overlay = binding.cropOverlay
        val drawable = iv.drawable ?: return
        val dw = drawable.intrinsicWidth
        val dh = drawable.intrinsicHeight
        if (dw <= 0 || dh <= 0 || iv.width <= 0 || iv.height <= 0) return

        val rect = RectF(0f, 0f, dw.toFloat(), dh.toFloat())
        iv.imageMatrix.mapRect(rect)
        val ivLoc = IntArray(2)
        val overlayLoc = IntArray(2)
        iv.getLocationInWindow(ivLoc)
        overlay.getLocationInWindow(overlayLoc)
        rect.offset(
            (ivLoc[0] - overlayLoc[0]).toFloat(),
            (ivLoc[1] - overlayLoc[1]).toFloat(),
        )
        overlay.setImageRect(rect, bmp.width, bmp.height)
    }

    private fun isCropSelectionFull(): Boolean {
        val n = binding.cropOverlay.cropRectNorm()
        return n.width() >= 0.999f && n.height() >= 0.999f
    }

    private fun setPercent(percent: Int) {
        if (busy) return
        binding.seekPercent.progress = percent
        updateInfo()
        syncControlsEnabled()
    }

    private fun selectAspectRatio(ratio: CropAspectRatio) {
        if (busy) return
        selectedRatio = ratio
        binding.cropOverlay.setAspectRatio(ratio)
        updateAspectRatioUi()
        updateInfo()
        syncControlsEnabled()
    }

    private fun resetCropToFull() {
        if (busy) return
        selectedRatio = CropAspectRatio.FREE
        binding.cropOverlay.resetToFull()
        updateAspectRatioUi()
        updateInfo()
        syncControlsEnabled()
    }

    private fun updateAspectRatioUi() {
        binding.btnRatioFree.isSelected = selectedRatio == CropAspectRatio.FREE
        binding.btnRatioOriginal.isSelected = selectedRatio == CropAspectRatio.ORIGINAL
        binding.btnRatioSquare.isSelected = selectedRatio == CropAspectRatio.SQUARE
        binding.btnRatio43.isSelected = selectedRatio == CropAspectRatio.RATIO_4_3
        binding.btnRatio34.isSelected = selectedRatio == CropAspectRatio.RATIO_3_4
        binding.btnRatio169.isSelected = selectedRatio == CropAspectRatio.RATIO_16_9
        binding.btnRatio916.isSelected = selectedRatio == CropAspectRatio.RATIO_9_16
    }

    private fun updateModeUi() {
        val bmp = current
        val img = source
        val has = bmp != null && img != null
        val cropMode = binding.rbCrop.isChecked
        val resizeMode = binding.rbResize.isChecked
        val rotateMode = binding.rbRotate.isChecked

        binding.emptyBrand.visibility = if (has) View.GONE else View.VISIBLE
        binding.fileHeader.visibility = if (has) View.VISIBLE else View.GONE
        binding.btnSave.visibility = if (has) View.VISIBLE else View.GONE

        binding.editorGlow.visibility = if (has) View.VISIBLE else View.GONE
        binding.ticksLeft.visibility = if (has) View.VISIBLE else View.GONE
        binding.ticksRight.visibility = if (has) View.VISIBLE else View.GONE
        binding.photoFrame.visibility = if (has) View.VISIBLE else View.GONE
        binding.cropOverlay.visibility = if (has && cropMode) View.VISIBLE else View.GONE
        binding.panelHost.visibility = if (has) View.VISIBLE else View.GONE

        binding.cropControls.visibility = if (has && cropMode) View.VISIBLE else View.GONE
        binding.resizeControls.visibility = if (has && resizeMode) View.VISIBLE else View.GONE
        binding.rotateControls.visibility = if (has && rotateMode) View.VISIBLE else View.GONE
        binding.btnApplyCrop.visibility = if (has && cropMode) View.VISIBLE else View.GONE
        binding.btnApplyResize.visibility = if (has && resizeMode) View.VISIBLE else View.GONE
        binding.rotateSummary.visibility = if (has && rotateMode) View.VISIBLE else View.GONE

        applyPhotoSquareCorners()

        if (has) {
            val name = currentDisplayName.ifBlank { getString(R.string.file_unknown) }
            binding.tvFileName.text = name
            binding.fileHeader.contentDescription =
                getString(R.string.change_image_description, name)
            binding.btnSave.contentDescription = getString(R.string.save_description)
        }

        updateInfo()
        syncControlsEnabled()
        if (has) binding.photoFrame.post { syncImageRect() }
    }

    internal fun beginBusy(showLoadingInfo: Boolean = false) {
        busy = true
        busyUiJob?.cancel()
        busyUiJob = lifecycleScope.launch {
            delay(BUSY_UI_DELAY_MS)
            if (!busy) return@launch
            visualBusy = true
            if (showLoadingInfo) {
                binding.busyIndicator.contentDescription = getString(R.string.loading)
            }
            syncControlsEnabled()
        }
    }

    internal fun endBusy() {
        busy = false
        busyUiJob?.cancel()
        busyUiJob = null
        visualBusy = false
        syncControlsEnabled()
    }

    private fun syncControlsEnabled() {
        val enabled = !visualBusy
        val has = current != null
        val interactive = enabled && has

        binding.btnPick.isEnabled = enabled
        binding.btnPick.alpha = if (enabled) 1f else 0.55f
        binding.fileHeader.isEnabled = interactive
        binding.fileHeader.alpha = if (interactive) 1f else 0.55f
        binding.btnSave.isEnabled = interactive
        binding.btnSave.alpha = if (interactive) 1f else 0.55f
        binding.btnFull.isEnabled = interactive

        binding.btnRatioFree.isEnabled = interactive
        binding.btnRatioOriginal.isEnabled = interactive
        binding.btnRatioSquare.isEnabled = interactive
        binding.btnRatio43.isEnabled = interactive
        binding.btnRatio34.isEnabled = interactive
        binding.btnRatio169.isEnabled = interactive
        binding.btnRatio916.isEnabled = interactive

        binding.seekPercent.isEnabled = interactive
        binding.btn25.isEnabled = interactive
        binding.btn50.isEnabled = interactive
        binding.btn75.isEnabled = interactive

        binding.btnApplyCrop.isEnabled = interactive && !isCropSelectionFull()
        binding.btnApplyResize.isEnabled = interactive && binding.seekPercent.progress < 100
        binding.cropOverlay.isEnabled = interactive

        binding.rbCrop.isEnabled = interactive
        binding.rbResize.isEnabled = interactive
        binding.rbRotate.isEnabled = interactive
        listOf(binding.rbCrop, binding.rbResize, binding.rbRotate).forEach {
            it.alpha = if (interactive) 1f else 0.55f
        }

        binding.btnRotateLeft.isEnabled = interactive
        binding.btnRotateRight.isEnabled = interactive
        binding.btnRotateLeft.alpha = if (interactive) 1f else 0.55f
        binding.btnRotateRight.alpha = if (interactive) 1f else 0.55f

        binding.busyIndicator.visibility = if (visualBusy) View.VISIBLE else View.GONE
        binding.emptyContent.visibility =
            if (!has && !visualBusy) View.VISIBLE else View.GONE
        updateFeedbackToastPosition()
    }

    private fun updateFeedbackToastPosition() {
        val lp = binding.feedbackToast.layoutParams as FrameLayout.LayoutParams
        val panelVisible = binding.panelHost.visibility == View.VISIBLE
        val baseMargin = dp(24f).roundToInt()
        val rightMargin = if (sidePanel && panelVisible) {
            binding.panelHost.width + baseMargin
        } else {
            baseMargin
        }
        val bottom = if (!sidePanel && panelVisible) {
            binding.panelHost.height + dp(14f).toInt()
        } else {
            navBottomInset + dp(14f).toInt()
        }
        if (lp.bottomMargin != bottom || lp.marginStart != baseMargin || lp.marginEnd != rightMargin) {
            lp.marginStart = baseMargin
            lp.marginEnd = rightMargin
            lp.bottomMargin = bottom
            binding.feedbackToast.layoutParams = lp
        }
    }

    /**
     * 浮在画布下缘 / 工作台上方的反馈胶囊，不拦截工作台操作。
     * 新消息会重置自动消失计时；错误提示停留 6 秒，其余 4.2 秒。
     */
    internal fun showFeedback(
        message: String,
        kind: FeedbackKind = FeedbackKind.INFO,
        durationMs: Long = if (kind == FeedbackKind.ERROR) FEEDBACK_ERROR_DURATION_MS else FEEDBACK_DURATION_MS,
        detail: String? = null,
    ) {
        val bgRes: Int
        val inkRes: Int
        val iconRes: Int
        when (kind) {
            FeedbackKind.SUCCESS -> {
                bgRes = R.color.feedback_success_bg
                inkRes = R.color.feedback_success_ink
                iconRes = R.drawable.ic_check
            }

            FeedbackKind.ERROR -> {
                bgRes = R.color.feedback_error_bg
                inkRes = R.color.feedback_error_ink
                iconRes = R.drawable.ic_alert
            }

            FeedbackKind.INFO -> {
                bgRes = R.color.feedback_info_bg
                inkRes = R.color.feedback_info_ink
                iconRes = R.drawable.ic_alert
            }
        }
        binding.toastBadge.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, bgRes))
        binding.toastIcon.setImageResource(iconRes)
        binding.toastIcon.imageTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, inkRes))
        binding.toastText.text = message
        binding.toastAction.visibility = View.GONE
        binding.feedbackToast.contentDescription = detail ?: message
        binding.feedbackToast.visibility = View.VISIBLE
        updateFeedbackToastPosition()
        feedbackJob?.cancel()
        feedbackJob = lifecycleScope.launch {
            delay(durationMs)
            binding.feedbackToast.visibility = View.GONE
        }
    }

    private fun updateInfo() {
        val p = binding.seekPercent.progress
        binding.tvPercent.text = String.format(Locale.ROOT, "%d", p)
        binding.btn25.isSelected = p == 25
        binding.btn50.isSelected = p == 50
        binding.btn75.isSelected = p == 75

        val img = source
        val bmp = current
        if (bmp == null || img == null) {
            binding.tvMetricOutput.text = ""
            binding.tvMetricOrigin.text = ""
            binding.tvResizeTarget.text = ""
            binding.tvResizeOrigin.text = ""
            binding.tvRotateAngle.text = getString(R.string.rotate_angle_value, 0)
            binding.tvRotateSize.text = ""
            return
        }
        val label = formatLabel(img)
        binding.tvFileMeta.text = getString(R.string.file_meta, bmp.width, bmp.height, label)

        when {
            binding.rbCrop.isChecked -> {
                val n = binding.cropOverlay.cropRectNorm()
                val selection = CropMath.pixelSelection(
                    CropRect(n.left, n.top, n.right, n.bottom),
                    bmp.width,
                    bmp.height,
                )
                val fitted = CropMath.constrainedRect(selectedRatio, bmp.width, bmp.height, selection)
                binding.tvMetricOutput.text =
                    getString(R.string.crop_size_value, fitted.width, fitted.height)
                binding.tvMetricOrigin.text =
                    getString(R.string.crop_origin_text, img.sourceWidth, img.sourceHeight, label)
            }

            binding.rbResize.isChecked -> {
                val tw = ImageMath.targetSize(bmp.width, p)
                val th = ImageMath.targetSize(bmp.height, p)
                binding.tvResizeTarget.text = getString(R.string.resize_target_value, tw, th)
                binding.tvResizeOrigin.text =
                    getString(R.string.crop_origin_text, img.sourceWidth, img.sourceHeight, label)
            }

            else -> {
                binding.tvRotateAngle.text = getString(R.string.rotate_angle_value, rotationDegrees)
                binding.tvRotateSize.text = getString(R.string.rotate_size_value, bmp.width, bmp.height)
            }
        }
    }

    private fun formatLabel(img: LoadedImage): String = when (img.format) {
        ImageFormat.Kind.JPEG -> getString(R.string.format_jpeg)
        ImageFormat.Kind.PNG -> getString(R.string.format_png)
        ImageFormat.Kind.WEBP -> getString(
            if (img.webpLossless) R.string.format_webp_lossless else R.string.format_webp,
        )
        ImageFormat.Kind.HEIF -> getString(R.string.format_heif)
        ImageFormat.Kind.UNKNOWN -> getString(R.string.format_jpeg)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
