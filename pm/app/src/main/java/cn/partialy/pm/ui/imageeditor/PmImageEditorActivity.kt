package cn.partialy.pm.ui.imageeditor

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityPmImageEditorBinding
import cn.partialy.pm.ui.imageupload.ImageUploadController
import cn.partialy.pm.ui.imageupload.PmImageExportHelper
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import coil.dispose
import coil.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 通用全屏图片预览与编辑页（裁剪 / 旋转 / 涂鸦 / 马赛克打码 + 多图切换 + 可选原图开关）。
 * 通过 [PmImageEditorContract] 调用，不耦合任何特定业务模块。
 */
class PmImageEditorActivity : BaseActivity() {

    private lateinit var binding: ActivityPmImageEditorBinding

    private val sourceUris = mutableListOf<Uri>()
    private val snapshots = mutableMapOf<Int, PmImageEditorView.EditSnapshot>()
    private val thumbnailHolders = mutableListOf<ThumbnailHolder>()
    private val bitmapRecycleLock = Any()
    private var exportingInIo: Boolean = false
    private val deferredRecycleBitmaps = HashSet<Bitmap>()
    private var currentIndex: Int = 0
    private var boundIndex: Int? = null
    private var allowOriginalToggle: Boolean = false
    private var sendOriginal: Boolean = false
    private var confirmBaseText: String = ""
    private var enableCrop: Boolean = true
    private var enableDoodle: Boolean = true
    private var enableMosaic: Boolean = true
    private var validateUploadSources: Boolean = false
    private var cropAspectRatio: Float? = null
    private var initialTool: PmEditorToolMode = PmEditorToolMode.NONE
    private var initialToolApplied: Boolean = false
    private var exporting: Boolean = false

    private val paletteColors = listOf(
        Color.parseColor("#FFFFFF"),
        Color.parseColor("#181B22"),
        Color.parseColor("#FF3B30"),
        Color.parseColor("#FFCC00"),
        Color.parseColor("#34C759"),
        Color.parseColor("#007AFF"),
        Color.parseColor("#AF52DE"),
    )
    private var selectedColorIndex: Int = 2 // 默认红色，标注/涂鸦辨识度最高
    private var selectedMosaicLevel: Int = 1 // 0=小, 1=中, 2=大

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawUris = intent.getStringArrayListExtra(PmImageEditorContract.EXTRA_URIS).orEmpty()
        rawUris.mapNotNull { it.takeIf(String::isNotBlank)?.let(Uri::parse) }.forEach(sourceUris::add)
        if (sourceUris.isEmpty()) {
            finish()
            return
        }

        currentIndex = intent.getIntExtra(PmImageEditorContract.EXTRA_INITIAL_INDEX, 0)
            .coerceIn(0, sourceUris.lastIndex)
        allowOriginalToggle = intent.getBooleanExtra(PmImageEditorContract.EXTRA_ALLOW_ORIGINAL_TOGGLE, false)
        sendOriginal = intent.getBooleanExtra(PmImageEditorContract.EXTRA_INITIAL_SEND_ORIGINAL, false)
        confirmBaseText = intent.getStringExtra(PmImageEditorContract.EXTRA_CONFIRM_BUTTON_TEXT)
            .orEmpty()
            .ifBlank { getString(R.string.pm_image_editor_confirm) }
        enableCrop = intent.getBooleanExtra(PmImageEditorContract.EXTRA_ENABLE_CROP, true)
        enableDoodle = intent.getBooleanExtra(PmImageEditorContract.EXTRA_ENABLE_DOODLE, true)
        enableMosaic = intent.getBooleanExtra(PmImageEditorContract.EXTRA_ENABLE_MOSAIC, true)
        validateUploadSources = intent.getBooleanExtra(PmImageEditorContract.EXTRA_VALIDATE_UPLOAD_SOURCES, false)
        cropAspectRatio = intent.getFloatExtra(PmImageEditorContract.EXTRA_CROP_ASPECT_RATIO, 0f)
            .takeIf { it > 0f }
        initialTool = intent.getStringExtra(PmImageEditorContract.EXTRA_INITIAL_TOOL)
            ?.let { raw -> PmEditorToolMode.entries.firstOrNull { it.name == raw } }
            ?: PmEditorToolMode.NONE

        binding = ActivityPmImageEditorBinding.inflate(layoutInflater)
        setContentView(binding.root)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = false)

        setupInsets()
        setupBackHandler()
        setupControls()
        renderOriginalToggle()
        renderConfirmButton()
        renderThumbnails()
        loadImageAt(currentIndex)
    }

    private fun recycleBitmaps(bitmaps: Collection<Bitmap>) {
        bitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    override fun onDestroy() {
        val allBitmaps = HashSet<Bitmap>()
        snapshots.values.forEach { snap ->
            allBitmaps.add(snap.initialBitmap)
            allBitmaps.add(snap.workingBitmap)
        }
        snapshots.clear()
        if (::binding.isInitialized) {
            binding.editorCanvasView.releaseOwnedResources(keepBitmaps = allBitmaps)
        }
        thumbnailHolders.forEach { holder ->
            holder.imageView.dispose()
            holder.imageView.setImageDrawable(null)
        }
        thumbnailHolders.clear()
        val recycleNow = synchronized(bitmapRecycleLock) {
            if (exportingInIo) {
                deferredRecycleBitmaps.addAll(allBitmaps)
                false
            } else {
                true
            }
        }
        if (recycleNow) {
            recycleBitmaps(allBitmaps)
        }
        super.onDestroy()
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.editorRoot) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            binding.editorTopBarHost.updatePadding(top = bars.top)
            binding.editorBottomBarHost.updatePadding(bottom = bars.bottom)
            insets
        }
    }

    private fun setupBackHandler() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (exporting) return
                if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                    setToolMode(PmEditorToolMode.NONE)
                    return
                }
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        })
    }

    private fun setupControls() {
        binding.editorCloseBtn.setOnClickListener {
            if (exporting) return@setOnClickListener
            if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                setToolMode(PmEditorToolMode.NONE)
            } else {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }

        binding.editorResetBtn.setOnClickListener {
            if (exporting) return@setOnClickListener
            binding.editorCanvasView.resetToOriginal()
        }

        binding.editorCanvasView.lockedCropAspect = cropAspectRatio
        binding.editorToolDoodleBtn.isVisible = enableDoodle
        binding.editorToolMosaicBtn.isVisible = enableMosaic
        binding.editorToolCropBtn.isVisible = enableCrop

        binding.editorToolDoodleBtn.setOnClickListener {
            val next = if (binding.editorCanvasView.toolMode == PmEditorToolMode.DOODLE) {
                PmEditorToolMode.NONE
            } else {
                PmEditorToolMode.DOODLE
            }
            setToolMode(next)
        }
        binding.editorToolMosaicBtn.setOnClickListener {
            val next = if (binding.editorCanvasView.toolMode == PmEditorToolMode.MOSAIC) {
                PmEditorToolMode.NONE
            } else {
                PmEditorToolMode.MOSAIC
            }
            setToolMode(next)
        }
        binding.editorToolCropBtn.setOnClickListener {
            val next = if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                PmEditorToolMode.NONE
            } else {
                PmEditorToolMode.CROP
            }
            setToolMode(next)
        }

        // 涂鸦色板
        binding.editorCanvasView.doodleColor = paletteColors[selectedColorIndex]
        buildColorPalette()

        binding.editorDoodleUndoBtn.setOnClickListener {
            binding.editorCanvasView.undo()
        }

        // 马赛克粗细与撤销
        binding.editorMosaicSmall.setOnClickListener { selectMosaicLevel(0) }
        binding.editorMosaicMedium.setOnClickListener { selectMosaicLevel(1) }
        binding.editorMosaicLarge.setOnClickListener { selectMosaicLevel(2) }
        selectMosaicLevel(selectedMosaicLevel)

        binding.editorMosaicUndoBtn.setOnClickListener {
            binding.editorCanvasView.undo()
        }

        // 裁剪子栏
        binding.editorCropCancelBtn.setOnClickListener {
            binding.editorCanvasView.resetCropBox()
            setToolMode(PmEditorToolMode.NONE)
        }
        binding.editorCropRotateBtn.setOnClickListener {
            binding.editorCanvasView.rotateClockwise90()
        }
        binding.editorCropResetBtn.setOnClickListener {
            binding.editorCanvasView.resetCropBox()
        }
        binding.editorCropApplyBtn.setOnClickListener {
            binding.editorCanvasView.applyCurrentCrop()
            setToolMode(PmEditorToolMode.NONE)
        }

        // 原图勾选
        binding.editorOriginalToggle.isVisible = allowOriginalToggle
        binding.editorOriginalToggle.setOnClickListener {
            sendOriginal = !sendOriginal
            renderOriginalToggle()
        }

        // 完成/发送
        binding.editorConfirmBtn.setOnClickListener {
            if (exporting || boundIndex != currentIndex) return@setOnClickListener
            if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                binding.editorCanvasView.applyCurrentCrop()
                setToolMode(PmEditorToolMode.NONE)
            }
            saveCurrentCanvasSnapshot()
            exportAndFinish()
        }

        binding.editorCanvasView.onStateChanged = {
            saveCurrentCanvasSnapshot()
            renderThumbnails()
            updateActionStates()
        }
    }

    private fun buildColorPalette() {
        binding.editorColorPalette.removeAllViews()
        paletteColors.forEachIndexed { idx, colorInt ->
            val selected = idx == selectedColorIndex
            val container = FrameLayout(this).apply {
                val size = dp(32)
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    selectedColorIndex = idx
                    binding.editorCanvasView.doodleColor = colorInt
                    buildColorPalette()
                }
            }
            val dotSize = dp(if (selected) 24 else 20)
            val dot = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorInt)
                    setStroke(dp(if (selected) 3 else 2), if (selected) Color.WHITE else Color.argb(170, 255, 255, 255))
                }
            }
            container.addView(dot)
            binding.editorColorPalette.addView(container)
        }
    }

    private fun selectMosaicLevel(level: Int) {
        selectedMosaicLevel = level.coerceIn(0, 2)
        binding.editorCanvasView.mosaicWidthFraction = when (selectedMosaicLevel) {
            0 -> 0.032f
            2 -> 0.088f
            else -> 0.055f
        }
        val views = listOf(binding.editorMosaicSmall, binding.editorMosaicMedium, binding.editorMosaicLarge)
        views.forEachIndexed { idx, tv ->
            if (idx == selectedMosaicLevel) {
                tv.setBackgroundResource(R.drawable.bg_editor_tool_active)
                tv.setTextColor(Color.WHITE)
            } else {
                tv.background = null
                tv.setTextColor(Color.argb(180, 255, 255, 255))
            }
        }
    }

    private fun setToolMode(mode: PmEditorToolMode) {
        binding.editorCanvasView.toolMode = mode
        binding.editorDoodleSubBar.isVisible = mode == PmEditorToolMode.DOODLE
        binding.editorMosaicSubBar.isVisible = mode == PmEditorToolMode.MOSAIC
        binding.editorCropSubBar.isVisible = mode == PmEditorToolMode.CROP
        binding.editorMainToolbar.isVisible = mode != PmEditorToolMode.CROP

        updateToolButtonTint(binding.editorToolDoodleBtn, mode == PmEditorToolMode.DOODLE)
        updateToolButtonTint(binding.editorToolMosaicBtn, mode == PmEditorToolMode.MOSAIC)
        updateToolButtonTint(binding.editorToolCropBtn, mode == PmEditorToolMode.CROP)
        updateActionStates()
    }

    private fun updateToolButtonTint(view: View, active: Boolean) {
        if (active) {
            view.setBackgroundResource(R.drawable.bg_editor_tool_active)
        } else {
            view.background = null
        }
    }

    private fun renderOriginalToggle() {
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (sendOriginal) {
                setColor(Color.parseColor("#0077FF"))
                setStroke(dp(2), Color.parseColor("#0077FF"))
            } else {
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.argb(180, 255, 255, 255))
            }
        }
        binding.editorOriginalDot.background = dot
        binding.editorOriginalLabel.setTextColor(
            if (sendOriginal) Color.WHITE else Color.argb(200, 255, 255, 255),
        )
    }

    private fun renderConfirmButton() {
        binding.editorConfirmBtn.text = if (sourceUris.size > 1) {
            "$confirmBaseText (${sourceUris.size})"
        } else {
            confirmBaseText
        }
    }

    private fun updateActionStates() {
        val title = if (sourceUris.size > 1) {
            "${currentIndex + 1} / ${sourceUris.size}"
        } else {
            getString(R.string.pm_image_editor_title)
        }
        binding.editorTitleText.text = title
        val canvasReady = boundIndex == currentIndex
        binding.editorCanvasView.isVisible = canvasReady
        binding.editorResetBtn.isVisible = canvasReady && binding.editorCanvasView.isEdited
        binding.editorToolCropBtn.isEnabled = canvasReady
        binding.editorToolDoodleBtn.isEnabled = canvasReady
        binding.editorToolMosaicBtn.isEnabled = canvasReady
        binding.editorConfirmBtn.isEnabled = canvasReady && !exporting
        val canUndo = binding.editorCanvasView.canUndo
        binding.editorDoodleUndoBtn.alpha = if (canUndo) 1f else 0.35f
        binding.editorDoodleUndoBtn.isEnabled = canUndo
        binding.editorMosaicUndoBtn.alpha = if (canUndo) 1f else 0.35f
        binding.editorMosaicUndoBtn.isEnabled = canUndo
    }

    private class ThumbnailHolder(
        val imageView: ImageView,
        val editedDot: View,
        val selectedBorder: View,
        var boundBitmap: Bitmap? = null,
        var loadedUri: Uri? = null,
    )

    private fun renderThumbnails() {
        val multi = sourceUris.size > 1
        binding.editorThumbStrip.isVisible = multi
        if (!multi) return

        if (thumbnailHolders.size != sourceUris.size) {
            binding.editorThumbContainer.removeAllViews()
            thumbnailHolders.clear()
            sourceUris.forEachIndexed { idx, _ ->
                val itemBox = FrameLayout(this).apply {
                    val side = dp(48)
                    layoutParams = LinearLayout.LayoutParams(side, side).apply {
                        marginEnd = dp(8)
                    }
                    setOnClickListener {
                        if (idx == boundIndex || binding.editorLoadingOverlay.isVisible || exporting) return@setOnClickListener
                        if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                            setToolMode(PmEditorToolMode.NONE)
                        }
                        saveCurrentCanvasSnapshot()
                        currentIndex = idx
                        renderThumbnails()
                        loadImageAt(idx)
                    }
                }

                val img = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    scaleType = ImageView.ScaleType.CENTER_CROP
                }
                itemBox.addView(img)

                val editedDot = View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(4)
                        marginEnd = dp(4)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#38BDF8"))
                    }
                    isVisible = false
                }
                itemBox.addView(editedDot)

                val border = View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    setBackgroundResource(R.drawable.bg_editor_thumb_selected)
                    isVisible = false
                }
                itemBox.addView(border)

                binding.editorThumbContainer.addView(itemBox)
                thumbnailHolders.add(ThumbnailHolder(img, editedDot, border))
            }
        }

        sourceUris.forEachIndexed { idx, uri ->
            val holder = thumbnailHolders[idx]
            val snap = snapshots[idx]
            val working = snap?.workingBitmap?.takeIf { !it.isRecycled }
            if (working != null) {
                if (holder.boundBitmap !== working) {
                    holder.imageView.dispose()
                    holder.imageView.setImageBitmap(working)
                    holder.boundBitmap = working
                    holder.loadedUri = null
                }
            } else if (holder.loadedUri != uri) {
                holder.imageView.load(uri)
                holder.boundBitmap = null
                holder.loadedUri = uri
            }
            holder.editedDot.isVisible = snap?.isEdited == true
            holder.selectedBorder.isVisible = idx == currentIndex
        }
    }

    private fun saveCurrentCanvasSnapshot() {
        val index = boundIndex ?: return
        val snap = binding.editorCanvasView.exportSnapshot() ?: return
        snapshots[index] = snap
    }

    private fun loadImageAt(index: Int) {
        boundIndex = null
        updateActionStates()
        val cached = snapshots[index]
        if (cached != null && !cached.workingBitmap.isRecycled) {
            boundIndex = index
            binding.editorCanvasView.bindSnapshot(cached)
            return
        }

        val uri = sourceUris.getOrNull(index) ?: return
        binding.editorLoadingOverlay.isVisible = true
        lifecycleScope.launch {
            val decoded = withContext(Dispatchers.IO) {
                decodeWorkingBitmap(uri)
            }
            if (currentIndex != index) {
                if (decoded != null && !decoded.isRecycled) decoded.recycle()
                return@launch
            }
            binding.editorLoadingOverlay.isVisible = false
            if (decoded == null) {
                PmMessage.error(this@PmImageEditorActivity, R.string.pm_image_editor_load_failed)
                if (sourceUris.size <= 1) finish()
                return@launch
            }
            val initialSnap = PmImageEditorView.EditSnapshot(
                initialBitmap = decoded,
                workingBitmap = decoded,
                strokes = emptyList(),
                hasBaseChanges = false,
            )
            snapshots[index] = initialSnap
            boundIndex = index
            binding.editorCanvasView.bindSnapshot(initialSnap)
            applyInitialToolIfNeeded()
        }
    }

    private fun applyInitialToolIfNeeded() {
        if (initialToolApplied) return
        initialToolApplied = true
        when (initialTool) {
            PmEditorToolMode.CROP -> if (enableCrop) setToolMode(PmEditorToolMode.CROP)
            PmEditorToolMode.DOODLE -> if (enableDoodle) setToolMode(PmEditorToolMode.DOODLE)
            PmEditorToolMode.MOSAIC -> if (enableMosaic) setToolMode(PmEditorToolMode.MOSAIC)
            PmEditorToolMode.NONE -> {
                if (cropAspectRatio != null && enableCrop && !enableDoodle && !enableMosaic) {
                    setToolMode(PmEditorToolMode.CROP)
                }
            }
        }
    }

    private fun decodeWorkingBitmap(uri: Uri): Bitmap? {
        return runCatching {
            val source = if (validateUploadSources) {
                ImageUploadController.sourceFromUri(this, uri)
            } else {
                ImageDecoder.createSource(contentResolver, uri)
            }
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                if (validateUploadSources) {
                    ImageUploadController.validateSourceDimensions(info.size.width, info.size.height)
                }
                val origW = info.size.width.coerceAtLeast(1)
                val origH = info.size.height.coerceAtLeast(1)
                val longEdge = max(origW, origH)
                if (longEdge > MAX_WORKING_EDGE) {
                    val ratio = MAX_WORKING_EDGE.toFloat() / longEdge.toFloat()
                    decoder.setTargetSize(
                        max(1, (origW * ratio).roundToInt()),
                        max(1, (origH * ratio).roundToInt()),
                    )
                }
            }
        }.getOrNull()
    }

    private fun exportAndFinish() {
        exporting = true
        binding.editorLoadingOverlay.isVisible = true
        val uriList = sourceUris.toList()
        val snapCopy = snapshots.toMap()

        lifecycleScope.launch {
            try {
                synchronized(bitmapRecycleLock) { exportingInIo = true }
                val outSources = ArrayList<String>(uriList.size)
                val outUris = ArrayList<String>(uriList.size)
                val outEdited = BooleanArray(uriList.size)
                val outWidths = IntArray(uriList.size)
                val outHeights = IntArray(uriList.size)

                withContext(Dispatchers.IO) {
                    val outDir = File(cacheDir, "pm_image_editor").apply { mkdirs() }
                    PmImageExportHelper.cleanupExpiredFiles(outDir)
                    uriList.forEachIndexed { idx, srcUri ->
                        val snap = snapCopy[idx]
                        outSources.add(srcUri.toString())
                        if (snap == null || !snap.isEdited) {
                            outUris.add(srcUri.toString())
                            outEdited[idx] = false
                            outWidths[idx] = snap?.workingBitmap?.width ?: 0
                            outHeights[idx] = snap?.workingBitmap?.height ?: 0
                        } else {
                            val rendered = PmImageEditorView.renderCompositeBitmap(snap.workingBitmap, snap.strokes)
                            try {
                                val hasAlpha = rendered.hasAlpha()
                                val ext = if (hasAlpha) "png" else "jpg"
                                val outFile = File(outDir, "edited_${UUID.randomUUID().toString().replace("-", "").take(12)}.$ext")
                                outFile.outputStream().use { stream ->
                                    val format = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                                    val quality = if (hasAlpha) 100 else 92
                                    check(rendered.compress(format, quality, stream)) {
                                        getString(R.string.pm_image_editor_export_failed)
                                    }
                                }
                                val providerUri = FileProvider.getUriForFile(
                                    this@PmImageEditorActivity,
                                    "$packageName.fileprovider",
                                    outFile,
                                )
                                outUris.add(providerUri.toString())
                                outEdited[idx] = true
                                outWidths[idx] = rendered.width
                                outHeights[idx] = rendered.height
                            } finally {
                                if (!rendered.isRecycled) rendered.recycle()
                            }
                        }
                    }
                }

                val data = Intent().apply {
                    putStringArrayListExtra(PmImageEditorContract.RESULT_SOURCE_URIS, outSources)
                    putStringArrayListExtra(PmImageEditorContract.RESULT_OUTPUT_URIS, outUris)
                    putExtra(PmImageEditorContract.RESULT_EDITED_FLAGS, outEdited)
                    putExtra(PmImageEditorContract.RESULT_WIDTHS, outWidths)
                    putExtra(PmImageEditorContract.RESULT_HEIGHTS, outHeights)
                    putExtra(PmImageEditorContract.RESULT_SEND_ORIGINAL, sendOriginal)
                }
                setResult(Activity.RESULT_OK, data)
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: Exception) {
                exporting = false
                binding.editorLoadingOverlay.isVisible = false
                PmMessage.error(
                    this@PmImageEditorActivity,
                    ex.message ?: getString(R.string.pm_image_editor_export_failed),
                )
            } finally {
                val toRecycle = synchronized(bitmapRecycleLock) {
                    exportingInIo = false
                    deferredRecycleBitmaps.toList().also { deferredRecycleBitmaps.clear() }
                }
                recycleBitmaps(toRecycle)
            }
        }
    }

    companion object {
        private const val MAX_WORKING_EDGE = 2048
    }
}
