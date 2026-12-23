package com.gcnyin.imagetool

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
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
import androidx.core.text.parseAsHtml
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.gcnyin.imagetool.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    companion object {
        /** 短操作（如旋转、剪裁）通常几十毫秒内完成，延迟后再置灰控件避免整块面板闪烁。 */
        internal const val BUSY_UI_DELAY_MS = 200L
    }

    private enum class FeedbackKind { INFO, SUCCESS, ERROR }

    private lateinit var binding: ActivityMainBinding

    /** 当前编辑中的位图（加载 → 剪裁/缩放循环替换）。 */
    private var current: Bitmap? = null

    /** 本次加载的源图片信息。 */
    private var source: LoadedImage? = null

    private var busy = false
    private var visualBusy = false
    private var busyUiJob: Job? = null
    private var feedbackJob: Job? = null
    /** 面板容器的基础留白（不含系统栏 inset），随竖屏底部 / 横屏右侧布局切换。 */
    private var panelHostBasePadding = intArrayOf(0, 0, 0, 0)

    private val checkedModeTypeface: Typeface by lazy {
        Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** 当前剪裁比例；加载新图和「全图」时复位为自由。 */
    private var selectedRatio = CropAspectRatio.FREE

    private val pickImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) loadImage(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupPanelOutline()
        applyResponsiveLayout()
        applySystemBarInsets()

        binding.btnPick.setOnClickListener { if (!busy) pickImage.launch("image/*") }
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
                binding.tvPercent.text = getString(R.string.percent_value, progress)
                binding.btn25.isSelected = progress == 25
                binding.btn50.isSelected = progress == 50
                binding.btn75.isSelected = progress == 75
                updateInfo()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })
        binding.ivImage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncImageRect() }
        binding.cropOverlay.onCropChanged = { updateInfo() }

        syncControlsEnabled()
        updateModeUi()
        updateAspectRatioUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyResponsiveLayout()
    }

    /**
     * 响应式布局：
     * - 竖屏 / 宽屏：底部悬浮面板（宽屏限宽 720dp 内容，对齐桌面版 MaxWidth）；
     * - 横屏且高度紧张（手机横屏）：面板改为右侧工具栏，避免底部面板把画布挤成一条。
     * 顶栏固定在上方，只有编辑区翻转；布局只有一份 XML，旋转时由这里改方向与权重，
     * 不重建 Activity，保留编辑状态。
     */
    private fun applyResponsiveLayout() {
        val config = resources.configuration
        val sidePanel = config.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            config.screenHeightDp < 600 && config.screenWidthDp >= 480

        binding.editorArea.orientation =
            if (sidePanel) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL

        val horizontalMargin = resources.getDimensionPixelSize(R.dimen.panel_margin_horizontal)
        val bottomMargin = resources.getDimensionPixelSize(R.dimen.panel_margin_bottom)
        val sideMargin = resources.getDimensionPixelSize(R.dimen.panel_side_margin)

        val canvasLp = binding.canvasHost.layoutParams as LinearLayout.LayoutParams
        val panelLp = binding.panelHost.layoutParams as LinearLayout.LayoutParams
        val panelContentLp = binding.panel.layoutParams as FrameLayout.LayoutParams
        if (sidePanel) {
            canvasLp.width = 0
            canvasLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            canvasLp.weight = 1f
            panelLp.width = resources.getDimensionPixelSize(R.dimen.panel_side_width)
            panelLp.height = ViewGroup.LayoutParams.MATCH_PARENT
            panelLp.weight = 0f
            panelLp.gravity = Gravity.NO_GRAVITY
            panelContentLp.gravity = Gravity.CENTER_VERTICAL
            panelHostBasePadding = intArrayOf(sideMargin, sideMargin, sideMargin, sideMargin)
        } else {
            canvasLp.width = ViewGroup.LayoutParams.MATCH_PARENT
            canvasLp.height = 0
            canvasLp.weight = 1f
            val maxWidth = resources.getDimensionPixelSize(R.dimen.panel_max_width)
            val screenWidthPx = config.screenWidthDp * resources.displayMetrics.density
            panelLp.width =
                if (screenWidthPx > maxWidth) maxWidth else ViewGroup.LayoutParams.MATCH_PARENT
            panelLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            panelLp.weight = 0f
            panelLp.gravity = Gravity.CENTER_HORIZONTAL
            panelContentLp.gravity = Gravity.TOP
            panelHostBasePadding = intArrayOf(horizontalMargin, 0, horizontalMargin, bottomMargin)
        }
        binding.canvasHost.layoutParams = canvasLp
        binding.panelHost.layoutParams = panelLp
        binding.panel.layoutParams = panelContentLp
        binding.panelHost.setPadding(
            panelHostBasePadding[0],
            panelHostBasePadding[1],
            panelHostBasePadding[2],
            panelHostBasePadding[3],
        )
        ViewCompat.requestApplyInsets(binding.root)
    }

    /**
     * Android 15（API 35）起系统对 targetSdk>=35 强制 edge-to-edge，布局会一直铺到
     * 状态栏 / 导航栏下面；这里自己把内容让开，避免照片顶部被状态栏压住、底部按钮被
     * 导航栏盖住。低版本上窗口本来就会让开，拿到的是 0 inset，行为不变。
     */
    private fun applySystemBarInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val panelHost = binding.panelHost
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            // 画布避开顶部/侧边；底部留给悬浮面板自己撑出，让面板底部留白铺到导航栏下面。
            view.setPadding(bars.left, bars.top, bars.right, 0)
            panelHost.setPadding(
                panelHostBasePadding[0],
                panelHostBasePadding[1],
                panelHostBasePadding[2],
                panelHostBasePadding[3] + bars.bottom,
            )
            insets
        }
    }

    /** 面板背景是 layer-list（渐变填充 + 渐变描边），默认 outline 是直角；这里补上圆角轮廓让阴影也圆角。 */
    private fun setupPanelOutline() {
        val radius = resources.getDimension(R.dimen.panel_corner_radius)
        binding.panel.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }

    // ---------------------------------------------------------------- 加载

    private fun loadImage(uri: Uri) {
        if (busy) return
        beginBusy(showLoadingInfo = true)
        lifecycleScope.launch {
            try {
                val img = withContext(Dispatchers.Default) {
                    ImageLoader.load(applicationContext, uri)
                }
                applyLoadedImage(img)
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

    internal fun applyLoadedImage(img: LoadedImage) {
        source = img
        replaceBitmap(img.bitmap)
        selectedRatio = CropAspectRatio.FREE
        binding.cropOverlay.resetToFull()
        syncImageRect()
        updateAspectRatioUi()
        updateModeUi()
    }

    // ---------------------------------------------------------------- 剪裁 / 缩放 / 旋转

    private fun applyCrop() {
        if (busy) return
        val bmp = current ?: return
        val norm = binding.cropOverlay.cropRectNorm()
        if (norm.width() >= 0.999f && norm.height() >= 0.999f) {
            showFeedback(getString(R.string.crop_no_change))
            return
        }
        runImageOp(getString(R.string.mode_crop)) { ImageOps.crop(bmp, norm, selectedRatio) }
    }

    private fun applyResize() {
        if (busy) return
        val bmp = current ?: return
        val percent = binding.seekPercent.progress
        if (percent >= 100) {
            showFeedback(getString(R.string.resize_no_change))
            return
        }
        runImageOp(getString(R.string.mode_resize)) { ImageOps.scaleByPercent(bmp, percent) }
    }

    private fun applyRotate(clockwise: Boolean) {
        if (busy) return
        val bmp = current ?: return
        runImageOp(getString(R.string.mode_rotate)) { ImageOps.rotate(bmp, clockwise) }
    }

    private fun runImageOp(name: String, op: (Bitmap) -> Bitmap) {
        val bmp = current ?: return
        if (busy) return
        beginBusy()
        lifecycleScope.launch {
            try {
                val next = withContext(Dispatchers.Default) { op(bmp) }
                replaceBitmap(next)
                syncImageRect()
                binding.cropOverlay.recenterToAspect()
                showFeedback(
                    getString(R.string.operation_done, name, next.width, next.height),
                    FeedbackKind.SUCCESS,
                )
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
                    getString(R.string.saved_to_gallery, path, kb),
                    FeedbackKind.SUCCESS,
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
    }

    /** 计算位图在 ImageView 中的实际显示区域（fitCenter），同步给剪裁覆盖层。 */
    private fun syncImageRect() {
        val bmp = current
        if (bmp == null) {
            binding.cropOverlay.setImageRect(null)
            return
        }
        val iv = binding.ivImage
        val dw = (iv.width - iv.paddingLeft - iv.paddingRight).toFloat()
        val dh = (iv.height - iv.paddingTop - iv.paddingBottom).toFloat()
        if (dw <= 0f || dh <= 0f) return
        val scale = minOf(dw / bmp.width, dh / bmp.height)
        val w = bmp.width * scale
        val h = bmp.height * scale
        val left = iv.paddingLeft + (dw - w) / 2f
        val top = iv.paddingTop + (dh - h) / 2f
        binding.cropOverlay.setImageRect(
            RectF(left, top, left + w, top + h),
            bmp.width,
            bmp.height,
        )
    }

    private fun setPercent(percent: Int) {
        if (busy) return
        binding.seekPercent.progress = percent
        binding.tvPercent.text = getString(R.string.percent_value, percent)
        updateInfo()
    }

    private fun selectAspectRatio(ratio: CropAspectRatio) {
        if (busy) return
        selectedRatio = ratio
        binding.cropOverlay.setAspectRatio(ratio)
        updateAspectRatioUi()
        updateInfo()
    }

    private fun resetCropToFull() {
        if (busy) return
        selectedRatio = CropAspectRatio.FREE
        binding.cropOverlay.resetToFull()
        updateAspectRatioUi()
        updateInfo()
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
        val has = current != null
        val cropMode = binding.rbCrop.isChecked
        val resizeMode = binding.rbResize.isChecked
        binding.btnPick.isActivated = !has
        binding.btnSave.isActivated = has
        for (mode in listOf(binding.rbCrop, binding.rbResize, binding.rbRotate)) {
            val target = if (mode.isChecked) checkedModeTypeface else Typeface.DEFAULT
            if (mode.typeface != target) mode.typeface = target
        }
        binding.emptyCard.visibility = if (has) View.GONE else View.VISIBLE
        // 没有图片时整块编辑面板收起，空态只保留顶栏的文件操作。
        binding.panelHost.visibility = if (has) View.VISIBLE else View.GONE
        binding.cropOverlay.visibility = if (has && cropMode) View.VISIBLE else View.GONE
        binding.cropControls.visibility = if (has && cropMode) View.VISIBLE else View.GONE
        binding.resizeControls.visibility = if (has && resizeMode) View.VISIBLE else View.GONE
        binding.rotateControls.visibility = if (has && binding.rbRotate.isChecked) View.VISIBLE else View.GONE
        binding.btnSave.isEnabled = has && !visualBusy
        updateInfo()
    }

    internal fun beginBusy(showLoadingInfo: Boolean = false) {
        busy = true
        busyUiJob?.cancel()
        busyUiJob = lifecycleScope.launch {
            delay(BUSY_UI_DELAY_MS)
            if (!busy) return@launch
            visualBusy = true
            syncControlsEnabled()
            if (showLoadingInfo) {
                binding.tvInfo.text = getString(R.string.loading)
            }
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
        binding.btnPick.isEnabled = enabled
        binding.btnFull.isEnabled = has && enabled
        binding.btnApplyCrop.isEnabled = has && enabled
        binding.btnApplyResize.isEnabled = has && enabled
        binding.btnRotateLeft.isEnabled = has && enabled
        binding.btnRotateRight.isEnabled = has && enabled
        binding.btnRatioFree.isEnabled = has && enabled
        binding.btnRatioOriginal.isEnabled = has && enabled
        binding.btnRatioSquare.isEnabled = has && enabled
        binding.btnRatio43.isEnabled = has && enabled
        binding.btnRatio34.isEnabled = has && enabled
        binding.btnRatio169.isEnabled = has && enabled
        binding.btnRatio916.isEnabled = has && enabled
        binding.btn25.isEnabled = enabled
        binding.btn50.isEnabled = enabled
        binding.btn75.isEnabled = enabled
        binding.seekPercent.isEnabled = enabled
        binding.rbCrop.isEnabled = enabled
        binding.rbResize.isEnabled = enabled
        binding.rbRotate.isEnabled = enabled
        binding.btnSave.isEnabled = has && enabled
        // 载入大图时先隐藏空态卡片并显示转圈；短操作不触发这段（延迟 200ms 才置灰）。
        binding.emptyCard.visibility = if (current == null && !visualBusy) View.VISIBLE else View.GONE
        binding.busyIndicator.visibility = if (visualBusy) View.VISIBLE else View.GONE
    }

    /**
     * 浮在画布底部的反馈胶囊（替代系统 Toast，样式对齐桌面端的成功小字/提示条）。
     * 新消息会重置自动消失计时；错误提示多留 2 秒，便于看清失败原因。
     */
    private fun showFeedback(
        message: String,
        kind: FeedbackKind = FeedbackKind.INFO,
        durationMs: Long = if (kind == FeedbackKind.ERROR) 6000L else 4000L,
    ) {
        val colorRes = when (kind) {
            FeedbackKind.INFO -> R.color.feedback_info
            FeedbackKind.SUCCESS -> R.color.feedback_success
            FeedbackKind.ERROR -> R.color.feedback_error
        }
        binding.toastDot.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(this, colorRes))
        binding.toastText.text = message
        binding.feedbackToast.visibility = View.VISIBLE
        feedbackJob?.cancel()
        feedbackJob = lifecycleScope.launch {
            delay(durationMs)
            binding.feedbackToast.visibility = View.GONE
        }
    }

    private fun updateInfo() {
        val img = source
        val bmp = current
        if (bmp == null || img == null) {
            binding.tvInfo.text = getString(R.string.no_image)
            return
        }
        val label = formatLabel(img)
        when {
            binding.rbCrop.isChecked -> {
                val n = binding.cropOverlay.cropRectNorm()
                val selection = CropMath.pixelSelection(
                    CropRect(n.left, n.top, n.right, n.bottom),
                    bmp.width,
                    bmp.height,
                )
                val fitted = CropMath.constrainedRect(selectedRatio, bmp.width, bmp.height, selection)
                binding.tvInfo.text = getString(
                    R.string.info_crop,
                    bmp.width,
                    bmp.height,
                    fitted.width,
                    fitted.height,
                    img.sourceWidth,
                    img.sourceHeight,
                    label,
                ).parseAsHtml()
            }

            binding.rbResize.isChecked -> {
                val p = binding.seekPercent.progress
                val tw = ImageMath.targetSize(bmp.width, p)
                val th = ImageMath.targetSize(bmp.height, p)
                binding.tvInfo.text = getString(
                    R.string.info_resize,
                    p,
                    bmp.width,
                    bmp.height,
                    tw,
                    th,
                    img.sourceWidth,
                    img.sourceHeight,
                    label,
                ).parseAsHtml()
            }

            else -> binding.tvInfo.text = getString(
                R.string.info_rotate,
                bmp.width,
                bmp.height,
                img.sourceWidth,
                img.sourceHeight,
                label,
            ).parseAsHtml()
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
}
