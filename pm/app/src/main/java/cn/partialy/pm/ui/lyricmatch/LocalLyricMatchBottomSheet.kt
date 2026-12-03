package cn.partialy.pm.ui.lyricmatch

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLyricMatchBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.validMatch
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 播放页本地歌曲歌词匹配底部弹窗：标题 + 音源下拉（默认 KG）+ 搜索行 + 3D 错位 3 卡舞台。
 */
class LocalLyricMatchBottomSheet private constructor(
    private val activity: ComponentActivity,
    private val target: SongInfo,
    private val songSearch: SongSearchRepository,
    private val lyricRepository: LyricRepository,
    private val localLyricMatches: LocalLyricMatchRepository,
    private val musicController: MusicController,
    private val configManager: ConfigManager,
) {
    private val binding = BottomSheetLyricMatchBinding.inflate(activity.layoutInflater)
    private val dialog = BottomSheetDialog(activity, R.style.ThemeOverlay_Pm_BottomSheetDialog)
    private val sheetScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var availableSources: List<SearchSource> = songSearch.lyricSources()
    private var selectedSource: SearchSource = SearchSource.KG.takeIf { it in availableSources }
        ?: availableSources.firstOrNull()
        ?: SearchSource.KG
    private var currentKeyword: String = target.name.trim()
    private var isSaving: Boolean = false
    private var isDismissed: Boolean = false

    private val cache = mutableMapOf<Pair<String, SearchSource>, LyricMatchDeckState>()
    private var loadJob: Job? = null
    private var saveJob: Job? = null
    private var sourcePopup: PopupWindow? = null
    private var confirmationDialog: Dialog? = null
    private val dotViews = mutableListOf<View>()

    init {
        setupWindowAndBehavior()
        setupViews()
        observeExternalChanges()
        initializeDefaultKeywordAndSearch()
    }

    fun dismiss() {
        if (isDismissed) return
        isDismissed = true
        loadJob?.cancel()
        saveJob?.cancel()
        sourcePopup?.dismiss()
        sourcePopup = null
        confirmationDialog?.dismiss()
        confirmationDialog = null
        binding.cardDeckView.release()
        sheetScope.cancel()
        PmMessage.unregister(dialog)
        if (dialog.isShowing) {
            dialog.dismiss()
        }
    }

    private fun setupWindowAndBehavior() {
        binding.root.setBackgroundResource(R.drawable.bg_lyric_settings_sheet)
        dialog.setContentView(binding.root)
        dialog.behavior.apply {
            state = BottomSheetBehavior.STATE_EXPANDED
            skipCollapsed = true
            isDraggable = true
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val baseBottomPadding = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val navInsets = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            view.updatePadding(bottom = baseBottomPadding + navInsets.bottom)
            insets
        }
        dialog.setOnShowListener {
            PmMessage.register(dialog)
        }
        dialog.onBackPressedDispatcher.addCallback(
            dialog,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (binding.cardDeckView.collapseIfExpanded()) {
                        return
                    }
                    isEnabled = false
                    dialog.onBackPressedDispatcher.onBackPressed()
                }
            },
        )
        dialog.setOnDismissListener {
            if (!isDismissed) {
                isDismissed = true
                loadJob?.cancel()
                saveJob?.cancel()
                sourcePopup?.dismiss()
                sourcePopup = null
                confirmationDialog?.dismiss()
                confirmationDialog = null
                binding.cardDeckView.release()
                sheetScope.cancel()
                PmMessage.unregister(dialog)
            }
        }
        dialog.show()
    }

    private fun setupViews() {
        updateSelectedSourceUi()

        binding.sourceSelectButton.setOnClickListener {
            if (!isSaving) showSourceDropdown()
        }

        binding.searchInput.doAfterTextChanged { editable ->
            binding.clearSearchButton.isVisible = !editable.isNullOrEmpty()
        }
        binding.clearSearchButton.setOnClickListener {
            if (isSaving) return@setOnClickListener
            binding.searchInput.text?.clear()
            binding.searchInput.requestFocus()
        }
        binding.searchButton.setOnClickListener {
            submitSearch()
        }
        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitSearch()
                true
            } else {
                false
            }
        }

        val horizontalInset = (16f * activity.resources.displayMetrics.density).roundToInt()
        binding.sheetContentStage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            binding.cardDeckView.setBoundsAnchors(
                collapsedTop = binding.deckPlaceholder.top,
                collapsedBottom = binding.deckPlaceholder.bottom,
                expandedTop = binding.searchRow.top,
                expandedBottom = binding.deckDotsContainer.bottom,
                horizontalInset = horizontalInset,
            )
        }

        binding.cardDeckView.onFocusChanged = { index, total ->
            updateDots(index, total)
        }
        binding.cardDeckView.onExpandProgressChanged = { progress ->
            val fadeOut = (1f - progress).coerceIn(0f, 1f)
            binding.searchRow.alpha = fadeOut
            val searchEnabled = !isSaving && progress < 0.05f
            binding.searchInput.isEnabled = searchEnabled
            binding.searchButton.isEnabled = searchEnabled
            binding.clearSearchButton.isEnabled = searchEnabled
            if (progress > 0.05f && binding.searchInput.hasFocus()) {
                hideKeyboard()
                binding.searchInput.clearFocus()
            }
            binding.deckDotsContainer.alpha = fadeOut
            binding.deckDotsContainer.isEnabled = progress < 0.05f
        }
        binding.cardDeckView.onUseCard = { item ->
            if (!isSaving) showConfirmDialog(item)
        }
    }

    private fun observeExternalChanges() {
        sheetScope.launch {
            musicController.currentSong.collect { current ->
                if (current == null || songIdentityKey(current) != songIdentityKey(target)) {
                    dismiss()
                }
            }
        }
        sheetScope.launch {
            configManager.runtimeChanges.collect {
                val updated = songSearch.lyricSources()
                availableSources = updated
                if (updated.isEmpty()) {
                    PmMessage.warning(activity, R.string.lyric_match_no_sources)
                    dismiss()
                    return@collect
                }
                if (selectedSource !in updated) {
                    selectedSource = SearchSource.KG.takeIf { it in updated } ?: updated.first()
                    updateSelectedSourceUi()
                    if (currentKeyword.isNotBlank()) {
                        loadCurrentSource()
                    }
                }
            }
        }
    }

    private fun initializeDefaultKeywordAndSearch() {
        if (currentKeyword.isNotBlank()) {
            binding.searchInput.setText(currentKeyword)
            binding.searchInput.setSelection(currentKeyword.length)
            loadCurrentSource()
            return
        }
        binding.cardDeckView.render(LyricMatchDeckState.Loading, isSaving)
        sheetScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                DownloadReadAccess.displayName(activity, target.id)?.substringBeforeLast('.')
            }.orEmpty().trim()
            if (isDismissed) return@launch
            currentKeyword = resolved
            if (resolved.isNotBlank()) {
                binding.searchInput.setText(resolved)
                binding.searchInput.setSelection(resolved.length)
                loadCurrentSource()
            } else {
                binding.cardDeckView.render(LyricMatchDeckState.Empty, isSaving)
            }
        }
    }

    private fun updateSelectedSourceUi() {
        SongSourceTagBinder.bind(
            binding.sourceSelectTag,
            selectedSource.songType,
            showKuwoMusicServiceLabel = selectedSource.showsMusicServiceKuwoLabel,
        )
        binding.sourceSelectName.text = selectedSource.lyricMatchDisplayName(activity)
    }

    private fun showSourceDropdown() {
        sourcePopup?.dismiss()
        val sources = songSearch.lyricSources().also { availableSources = it }
        if (sources.isEmpty()) {
            PmMessage.warning(activity, R.string.lyric_match_no_sources, dialog = dialog)
            return
        }
        val content = LayoutInflater.from(activity).inflate(R.layout.layout_search_source_dropdown, null, false)
        val container = content.findViewById<LinearLayout>(R.id.searchSourceOptionsContainer)

        sources.forEach { source ->
            val row = LayoutInflater.from(activity).inflate(R.layout.item_lyric_match_source_option, container, false)
            val tagView = row.findViewById<TextView>(R.id.sourceOptionTag)
            val nameView = row.findViewById<TextView>(R.id.sourceOptionName)
            val checkView = row.findViewById<ImageView>(R.id.sourceOptionCheck)

            SongSourceTagBinder.bind(
                tagView,
                source.songType,
                showKuwoMusicServiceLabel = source.showsMusicServiceKuwoLabel,
            )
            val displayName = source.lyricMatchDisplayName(activity)
            nameView.text = displayName
            checkView.visibility = if (source == selectedSource) View.VISIBLE else View.INVISIBLE
            row.contentDescription = activity.getString(R.string.search_source_option_cd, displayName)
            row.setOnClickListener {
                sourcePopup?.dismiss()
                if (source != selectedSource) {
                    selectedSource = source
                    updateSelectedSourceUi()
                    if (currentKeyword.isNotBlank()) {
                        loadCurrentSource()
                    }
                }
            }
            container.addView(row)
        }

        val density = activity.resources.displayMetrics.density
        val popupWidth = (156f * density).roundToInt()
        sourcePopup = PopupWindow(
            content,
            popupWidth,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            true,
        ).apply {
            isOutsideTouchable = true
            elevation = 8f * density
            showAsDropDown(binding.sourceSelectButton, binding.sourceSelectButton.width - popupWidth, (6f * density).roundToInt())
        }
    }

    private fun submitSearch() {
        if (isSaving) return
        val input = binding.searchInput.text?.toString()?.trim().orEmpty()
        if (input.isBlank()) {
            PmMessage.warning(activity, R.string.lyric_match_keyword, dialog = dialog)
            return
        }
        hideKeyboard()
        binding.searchInput.clearFocus()
        currentKeyword = input
        loadCurrentSource()
    }

    private fun hideKeyboard() {
        activity.getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
    }

    private fun loadCurrentSource() {
        val keyword = currentKeyword.trim()
        val source = selectedSource
        if (keyword.isBlank()) {
            binding.cardDeckView.render(LyricMatchDeckState.Empty, isSaving)
            return
        }
        loadJob?.cancel()
        cache[keyword to source]?.let { cached ->
            binding.cardDeckView.render(cached, isSaving)
            return
        }

        binding.cardDeckView.render(LyricMatchDeckState.Loading, isSaving)
        loadJob = sheetScope.launch {
            val resultState = fetchSourceCandidates(source, keyword)
            ensureActive()
            if (resultState != null) {
                cache[keyword to source] = resultState
                binding.cardDeckView.render(resultState, isSaving)
            } else {
                // 网络错误/超时不写缓存，切换数据源回来可重新请求
                binding.cardDeckView.render(LyricMatchDeckState.Empty, isSaving)
            }
        }
    }

    private suspend fun fetchSourceCandidates(source: SearchSource, keyword: String): LyricMatchDeckState? {
        return try {
            val page = withTimeout(15_000L) {
                songSearch.page(source, keyword, 1, 3, preview = true)
            }
            if (page.rows.isEmpty()) return LyricMatchDeckState.Empty

            val cards = coroutineScope {
                page.rows.take(3).map { row ->
                    async {
                        runCatching {
                            val raw = withTimeout(15_000L) {
                                lyricRepository.fetchMatchCandidate(row.toSongInfo())
                            } ?: return@runCatching null
                            val parsed = withContext(Dispatchers.Default) { validMatch(raw) }
                                ?: return@runCatching null
                            val allLines = parsed.lines
                                .asSequence()
                                .mapNotNull { line ->
                                    val text = line.lineText.trim()
                                    if (text.isBlank()) return@mapNotNull null
                                    val sec = line.startTime.coerceAtLeast(0L) / 1000L
                                    val timeText = String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60)
                                    LyricMatchTimedLine(timeText = timeText, text = text)
                                }
                                .toList()
                            if (allLines.isEmpty()) return@runCatching null
                            val previewLines = allLines.take(5).map { it.text }
                            LyricMatchCardItem(
                                source = source,
                                row = row,
                                raw = raw,
                                preview = parsed,
                                previewLines = previewLines,
                                allLines = allLines,
                            )
                        }.getOrNull()
                    }
                }.awaitAll().filterNotNull()
            }

            if (cards.isEmpty()) LyricMatchDeckState.Empty else LyricMatchDeckState.Ready(cards)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    private fun updateDots(activeIndex: Int, total: Int) {
        val container = binding.deckDotsContainer
        if (total <= 1) {
            container.visibility = View.INVISIBLE
            container.removeAllViews()
            dotViews.clear()
            return
        }
        container.visibility = View.VISIBLE
        val density = activity.resources.displayMetrics.density
        val activeColor = ContextCompat.getColor(activity, R.color.blue_selected)
        val inactiveColor = ContextCompat.getColor(activity, R.color.lyric_match_dot_inactive)
        val heightPx = (6f * density).roundToInt()
        val marginPx = (3f * density).roundToInt()

        if (dotViews.size != total) {
            container.removeAllViews()
            dotViews.clear()
            repeat(total) { idx ->
                val dot = View(activity).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = heightPx / 2f
                    }
                    setOnClickListener {
                        if (!isSaving) binding.cardDeckView.animateToIndex(idx)
                    }
                }
                val lp = LinearLayout.LayoutParams(heightPx, heightPx).apply {
                    marginStart = marginPx
                    marginEnd = marginPx
                }
                container.addView(dot, lp)
                dotViews.add(dot)
            }
        }

        dotViews.forEachIndexed { idx, dot ->
            val selected = idx == activeIndex
            val targetWidth = ((if (selected) 20f else 6f) * density).roundToInt()
            val lp = dot.layoutParams
            if (lp.width != targetWidth) {
                lp.width = targetWidth
                dot.layoutParams = lp
            }
            (dot.background as? GradientDrawable)?.color = ColorStateList.valueOf(
                if (selected) activeColor else inactiveColor,
            )
        }
    }

    private fun showConfirmDialog(item: LyricMatchCardItem) {
        confirmationDialog?.dismiss()
        val duration = target.durationMs
        val remote = item.row.durationSec?.toLong()?.times(1000L)
        val mismatch = duration != null && remote != null && duration > 0 && remote > 0 &&
            abs(duration - remote) > maxOf(8000L, duration / 20L)
        val modeName = activity.getString(
            if (item.preview.hasWordTiming) R.string.lyric_match_word else R.string.lyric_match_line,
        )
        val message = buildString {
            append(activity.getString(R.string.lyric_match_confirm_message, item.row.title, target.name))
            append("\n").append(item.row.artist)
            append(" · ").append(item.source.lyricMatchDisplayName(activity))
            append(" · ").append(modeName)
            if (mismatch) append("\n\n").append(activity.getString(R.string.lyric_match_version_warning))
        }
        confirmationDialog = PmMinimalDialog.show(
            activity,
            title = activity.getString(R.string.lyric_match_confirm_title),
            message = message,
            cancelText = activity.getString(R.string.lyric_match_cancel),
            confirmText = activity.getString(R.string.lyric_match_confirm),
            onConfirm = { saveSelection(item) },
        ).apply {
            setOnDismissListener { confirmationDialog = null }
        }
    }

    private fun saveSelection(item: LyricMatchCardItem) {
        if (isSaving || isDismissed) return
        val current = musicController.currentSong.value
        if (current == null || songIdentityKey(current) != songIdentityKey(target)) {
            dismiss()
            return
        }
        setSavingState(true)
        saveJob = sheetScope.launch {
            try {
                localLyricMatches.save(target, item.row.toSongInfo(), item.raw)
                dismiss()
                PmMessage.success(activity, R.string.lyric_match_success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                setSavingState(false)
                PmMessage.error(activity, R.string.lyric_match_save_failed, dialog = dialog)
            }
        }
    }

    private fun setSavingState(saving: Boolean) {
        isSaving = saving
        binding.searchInput.isEnabled = !saving
        binding.searchButton.isEnabled = !saving
        binding.clearSearchButton.isEnabled = !saving
        binding.sourceSelectButton.isEnabled = !saving
        binding.cardDeckView.updateSaving(saving)
    }

    companion object {
        fun show(
            activity: ComponentActivity,
            target: SongInfo,
            songSearch: SongSearchRepository,
            lyricRepository: LyricRepository,
            localLyricMatches: LocalLyricMatchRepository,
            musicController: MusicController,
            configManager: ConfigManager,
        ): LocalLyricMatchBottomSheet? {
            if (target.type != SongType.LOCAL || !target.availableForPlayback) return null
            return LocalLyricMatchBottomSheet(
                activity = activity,
                target = target.copy(embeddedCoverArt = null),
                songSearch = songSearch,
                lyricRepository = lyricRepository,
                localLyricMatches = localLyricMatches,
                musicController = musicController,
                configManager = configManager,
            )
        }
    }
}
