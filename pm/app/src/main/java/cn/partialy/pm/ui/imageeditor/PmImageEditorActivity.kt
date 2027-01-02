package cn.partialy.pm.ui.imageeditor

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import cn.partialy.pm.ui.imageupload.PmImageExportHelper
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 通用全屏图片预览与编辑页（裁剪 / 旋转 / 涂鸦 / 马赛克打码 + 多图切换 + 可选原图开关）。
 * 通过 [PmImageEditorContract] 调用，不耦合任何特定业务模块。
 */
class PmImageEditorActivity : BaseActivity() {

    private lateinit var binding: ActivityPmImageEditorBinding

    private val sourceUris = mutableListOf<Uri>()
    private val histories = mutableMapOf<Int, PmImageEditHistory>()
    private val thumbnailHolders = mutableListOf<ThumbnailHolder>()
    private var currentIndex: Int = 0
    private var boundIndex: Int? = null
    private var allowOriginalToggle: Boolean = false
    private var sendOriginal: Boolean = false
    private var confirmBaseText: String = ""
    private var enableCrop: Boolean = true
    private var enableDoodle: Boolean = true
    private var enableMosaic: Boolean = true
    private var cropAspectRatio: Float? = null
    private var initialTool: PmEditorToolMode = PmEditorToolMode.NONE
    private var initialToolApplied: Boolean = false
    private var exporting = false
    private var editing = false
    private var loading = false
    private val busy get() = exporting || editing || loading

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
        cropAspectRatio = intent.getFloatExtra(PmImageEditorContract.EXTRA_CROP_ASPECT_RATIO, 0f)
            .takeIf { it.isFinite() && it > 0f }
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

    override fun onDestroy() {
        if (::binding.isInitialized) binding.editorCanvasView.clear()
        thumbnailHolders.forEach { holder ->
            holder.job?.cancel()
            holder.imageView.setImageDrawable(null)
        }
        thumbnailHolders.clear()
        histories.clear()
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
                if (busy) {
                    setResult(Activity.RESULT_CANCELED)
                    finish()
                    return
                }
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
            if (busy) {
                setResult(Activity.RESULT_CANCELED)
                finish()
                return@setOnClickListener
            }
            if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                setToolMode(PmEditorToolMode.NONE)
            } else {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }

        binding.editorResetBtn.setOnClickListener {
            if (busy) return@setOnClickListener
            changeHistory { it.reset() }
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
            changeHistory { it.undo() }
        }

        // 马赛克粗细与撤销
        binding.editorMosaicSmall.setOnClickListener { selectMosaicLevel(0) }
        binding.editorMosaicMedium.setOnClickListener { selectMosaicLevel(1) }
        binding.editorMosaicLarge.setOnClickListener { selectMosaicLevel(2) }
        selectMosaicLevel(selectedMosaicLevel)

        binding.editorMosaicUndoBtn.setOnClickListener {
            changeHistory { it.undo() }
        }

        // 裁剪子栏
        binding.editorCropCancelBtn.setOnClickListener {
            binding.editorCanvasView.resetCropBox()
            setToolMode(PmEditorToolMode.NONE)
        }
        binding.editorCropRotateBtn.setOnClickListener {
            applyOperation(PmImageEditOperation.Rotate)
        }
        binding.editorCropResetBtn.setOnClickListener {
            binding.editorCanvasView.resetCropBox()
        }
        binding.editorCropApplyBtn.setOnClickListener {
            val crop = binding.editorCanvasView.cropOperation()
            if (crop != null) applyOperation(crop) { setToolMode(PmEditorToolMode.NONE) }
            else setToolMode(PmEditorToolMode.NONE)
        }

        // 原图勾选
        binding.editorOriginalToggle.isVisible = allowOriginalToggle
        binding.editorOriginalToggle.setOnClickListener {
            sendOriginal = !sendOriginal
            renderOriginalToggle()
        }

        // 完成/发送
        binding.editorConfirmBtn.setOnClickListener {
            if (busy || boundIndex != currentIndex) return@setOnClickListener
            val crop = if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                binding.editorCanvasView.cropOperation()
            } else null
            if (crop != null) {
                applyOperation(crop) {
                    setToolMode(PmEditorToolMode.NONE)
                    exportAndFinish()
                }
            } else {
                setToolMode(PmEditorToolMode.NONE)
                exportAndFinish()
            }
        }

        binding.editorCanvasView.onStateChanged = {
            saveCurrentHistory()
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

    private fun setControlsEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) setControlsEnabled(view.getChildAt(index), enabled)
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
        val ready = canvasReady && !busy
        binding.editorLoadingOverlay.isVisible = busy
        binding.editorCanvasView.isVisible = canvasReady
        binding.editorCanvasView.isEnabled = ready
        setControlsEnabled(binding.editorBottomBarHost, !busy)
        binding.editorResetBtn.isVisible = canvasReady && binding.editorCanvasView.isEdited
        binding.editorResetBtn.isEnabled = ready
        binding.editorToolCropBtn.isEnabled = ready
        binding.editorToolDoodleBtn.isEnabled = ready
        binding.editorToolMosaicBtn.isEnabled = ready
        binding.editorConfirmBtn.isEnabled = ready
        binding.editorCropApplyBtn.isEnabled = ready
        binding.editorCropRotateBtn.isEnabled = ready
        binding.editorOriginalToggle.isEnabled = ready
        val canUndo = ready && binding.editorCanvasView.canUndo
        binding.editorDoodleUndoBtn.alpha = if (canUndo) 1f else 0.35f
        binding.editorDoodleUndoBtn.isEnabled = canUndo
        binding.editorMosaicUndoBtn.alpha = if (canUndo) 1f else 0.35f
        binding.editorMosaicUndoBtn.isEnabled = canUndo
    }

    private class ThumbnailHolder(
        val imageView: ImageView,
        val editedDot: View,
        val selectedBorder: View,
        var requestedHistory: PmImageEditHistory? = null,
        var job: Job? = null,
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
                        if (idx == boundIndex || busy) return@setOnClickListener
                        if (binding.editorCanvasView.toolMode == PmEditorToolMode.CROP) {
                            setToolMode(PmEditorToolMode.NONE)
                        }
                        saveCurrentHistory()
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
            val history = histories[idx] ?: PmImageEditHistory()
            if (holder.requestedHistory != history) {
                holder.requestedHistory = history
                holder.job?.cancel()
                val active = binding.editorCanvasView.exportSnapshot()
                    ?.takeIf { boundIndex == idx && it.history == history }
                holder.job = lifecycleScope.launch {
                    // 先让当前图片的解码和编辑进入串行工作队列。
                    delay(180)
                    val thumbnail = try {
                        runInterruptible(PmImageEditorRenderer.dispatcher) {
                            val maxEdge = dp(96)
                            val value = active ?: PmImageEditorRenderer.load(
                                this@PmImageEditorActivity, uri, history, maxEdge = maxEdge,
                                allowSvg = allowOriginalToggle,
                            )
                            PmImageEditorRenderer.thumbnail(value, maxEdge)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    if (holder.requestedHistory == history) holder.imageView.setImageBitmap(thumbnail)
                }
            }
            holder.editedDot.isVisible = history.isEdited
            holder.selectedBorder.isVisible = idx == currentIndex
        }
    }

    private fun saveCurrentHistory() {
        val index = boundIndex ?: return
        val value = binding.editorCanvasView.exportSnapshot() ?: return
        histories[index] = value.history
    }

    private fun loadImageAt(index: Int) {
        val uri = sourceUris.getOrNull(index) ?: return
        boundIndex = null
        binding.editorCanvasView.clear()
        loading = true
        updateActionStates()
        val history = histories[index] ?: PmImageEditHistory()
        lifecycleScope.launch {
            try {
                val decoded = runInterruptible(PmImageEditorRenderer.dispatcher) {
                    PmImageEditorRenderer.load(this@PmImageEditorActivity, uri, history, allowSvg = allowOriginalToggle)
                }
                if (currentIndex != index || isFinishing) return@launch
                boundIndex = index
                binding.editorCanvasView.bindSnapshot(decoded)
                applyInitialToolIfNeeded()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.error(this@PmImageEditorActivity, R.string.pm_image_editor_load_failed)
                if (sourceUris.size <= 1) finish()
            } finally {
                loading = false
                updateActionStates()
            }
        }
    }

    private fun changeHistory(change: (PmImageEditHistory) -> PmImageEditHistory) {
        val snapshot = binding.editorCanvasView.exportSnapshot() ?: return
        val next = change(snapshot.history)
        if (next == snapshot.history) return
        runEdit({
            if (next.operations.size == snapshot.history.operations.size - 1 &&
                snapshot.history.operations.lastOrNull() is PmImageEditOperation.Stroke
            ) {
                snapshot.copy(history = next, strokes = snapshot.strokes.dropLast(1))
            } else PmImageEditorRenderer.replay(snapshot, next)
        })
    }

    private fun applyOperation(operation: PmImageEditOperation, onApplied: () -> Unit = {}) {
        val snapshot = binding.editorCanvasView.exportSnapshot() ?: return
        runEdit({ PmImageEditorRenderer.apply(snapshot, operation) }, onApplied)
    }

    private fun runEdit(render: () -> PmImageEditSnapshot, onApplied: () -> Unit = {}) {
        if (busy || boundIndex != currentIndex) return
        editing = true
        updateActionStates()
        lifecycleScope.launch {
            var applied = false
            try {
                val result = runInterruptible(PmImageEditorRenderer.dispatcher) { render() }
                if (!isFinishing) {
                    binding.editorCanvasView.bindSnapshot(result)
                    applied = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.error(this@PmImageEditorActivity, R.string.pm_image_editor_export_failed)
            } finally {
                editing = false
                updateActionStates()
            }
            if (applied) onApplied()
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

    private fun exportAndFinish() {
        if (busy) return
        saveCurrentHistory()
        exporting = true
        thumbnailHolders.forEach {
            if (it.job?.isActive == true) {
                it.job?.cancel()
                it.requestedHistory = null
            }
        }
        updateActionStates()
        val uriList = sourceUris.toList()
        val historyCopy = histories.toMap()
        val original = sendOriginal

        lifecycleScope.launch {
            val createdFiles = mutableListOf<File>()
            var delivered = false
            try {
                val outSources = ArrayList<String>(uriList.size)
                val outUris = ArrayList<String>(uriList.size)
                val outEdited = BooleanArray(uriList.size)
                val outWidths = IntArray(uriList.size)
                val outHeights = IntArray(uriList.size)
                val outDir = File(cacheDir, "pm_image_editor")
                runInterruptible(PmImageEditorRenderer.dispatcher) {
                    outDir.mkdirs()
                    PmImageExportHelper.cleanupExpiredFiles(outDir)
                }

                for ((idx, srcUri) in uriList.withIndex()) {
                    ensureActive()
                    val history = historyCopy[idx] ?: PmImageEditHistory()
                    val result = runInterruptible(PmImageEditorRenderer.dispatcher) {
                        // 未访问或未编辑的原图也必须完成有界解码校验。
                        val value = PmImageEditorRenderer.load(
                            this@PmImageEditorActivity, srcUri, history,
                            maxEdge = if (history.isEdited) 2048 else 96,
                            allowSvg = allowOriginalToggle,
                        )
                        if (!history.isEdited) {
                            Triple(srcUri.toString(), value.sourceWidth, value.sourceHeight)
                        } else {
                            val rendered = PmImageEditorRenderer.composite(value.workingBitmap, value.strokes)
                            try {
                                val hasAlpha = rendered.hasAlpha()
                                val ext = if (hasAlpha) "png" else "jpg"
                                val outFile = File(outDir, "edited_${UUID.randomUUID()}.$ext")
                                createdFiles.add(outFile)
                                outFile.outputStream().use { stream ->
                                    val format = if (hasAlpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                                    check(rendered.compress(format, if (hasAlpha) 100 else 92, stream)) {
                                        getString(R.string.pm_image_editor_export_failed)
                                    }
                                }
                                val providerUri = FileProvider.getUriForFile(
                                    this@PmImageEditorActivity, "$packageName.fileprovider", outFile,
                                )
                                Triple(providerUri.toString(), rendered.width, rendered.height)
                            } finally {
                                rendered.recycle()
                            }
                        }
                    }
                    outSources.add(srcUri.toString())
                    outUris.add(result.first)
                    outEdited[idx] = history.isEdited
                    outWidths[idx] = result.second
                    outHeights[idx] = result.third
                }

                ensureActive()
                if (isFinishing) return@launch
                val data = Intent().apply {
                    putStringArrayListExtra(PmImageEditorContract.RESULT_SOURCE_URIS, outSources)
                    putStringArrayListExtra(PmImageEditorContract.RESULT_OUTPUT_URIS, outUris)
                    putExtra(PmImageEditorContract.RESULT_EDITED_FLAGS, outEdited)
                    putExtra(PmImageEditorContract.RESULT_WIDTHS, outWidths)
                    putExtra(PmImageEditorContract.RESULT_HEIGHTS, outHeights)
                    putExtra(PmImageEditorContract.RESULT_SEND_ORIGINAL, original)
                }
                setResult(Activity.RESULT_OK, data)
                delivered = true
                finish()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: Exception) {
                if (!isFinishing) PmMessage.error(
                    this@PmImageEditorActivity,
                    ex.message ?: getString(R.string.pm_image_editor_export_failed),
                )
            } finally {
                if (!delivered) withContext(NonCancellable + Dispatchers.IO) {
                    createdFiles.forEach { it.delete() }
                }
                exporting = false
                if (!isFinishing) {
                    renderThumbnails()
                    updateActionStates()
                }
            }
        }
    }
}
