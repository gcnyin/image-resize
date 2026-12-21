package com.gcnyin.imagetool

import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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

    private lateinit var binding: ActivityMainBinding

    /** 当前编辑中的位图（加载 → 剪裁/缩放循环替换）。 */
    private var current: Bitmap? = null

    /** 本次加载的源图片信息。 */
    private var source: LoadedImage? = null

    private var busy = false
    private var visualBusy = false
    private var busyUiJob: Job? = null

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

    /**
     * Android 15（API 35）起系统对 targetSdk>=35 强制 edge-to-edge，布局会一直铺到
     * 状态栏 / 导航栏下面；这里自己把内容让开，避免照片顶部被状态栏压住、底部按钮被
     * 导航栏盖住。低版本上窗口本来就会让开，拿到的是 0 inset，行为不变。
     */
    private fun applySystemBarInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val panel = binding.panel
        val panelPadding = intArrayOf(
            panel.paddingLeft,
            panel.paddingTop,
            panel.paddingRight,
            panel.paddingBottom,
        )
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            // 画布避开顶部/侧边；底部留给面板自己撑出，让面板背景铺到导航栏下面。
            view.setPadding(bars.left, bars.top, bars.right, 0)
            panel.setPadding(
                panelPadding[0],
                panelPadding[1],
                panelPadding[2],
                panelPadding[3] + bars.bottom,
            )
            insets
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
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.load_failed, t.message.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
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
    }

    // ---------------------------------------------------------------- 剪裁 / 缩放 / 旋转

    private fun applyCrop() {
        if (busy) return
        val bmp = current ?: return
        val norm = binding.cropOverlay.cropRectNorm()
        if (norm.width() >= 0.999f && norm.height() >= 0.999f) {
            Toast.makeText(this, getString(R.string.crop_no_change), Toast.LENGTH_SHORT).show()
            return
        }
        runImageOp(getString(R.string.mode_crop)) { ImageOps.crop(bmp, norm, selectedRatio) }
    }

    private fun applyResize() {
        if (busy) return
        val bmp = current ?: return
        val percent = binding.seekPercent.progress
        if (percent >= 100) {
            Toast.makeText(this, getString(R.string.resize_no_change), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.operation_done, name, next.width, next.height),
                    Toast.LENGTH_SHORT,
                ).show()
            } catch (t: Throwable) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.operation_failed, name, t.message.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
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
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.saved_to_gallery, path, kb),
                    Toast.LENGTH_LONG,
                ).show()
            } catch (t: Throwable) {
                Toast.makeText(
                    this@MainActivity,
                    getString(R.string.save_failed, t.message.orEmpty()),
                    Toast.LENGTH_LONG,
                ).show()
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
        binding.tvEmpty.visibility = if (has) View.GONE else View.VISIBLE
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
