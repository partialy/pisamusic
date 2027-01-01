package cn.partialy.pm.ui.localmedia

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetLocalMediaMatchConfirmBinding
import cn.partialy.pm.databinding.ItemPmBatchSongBinding
import cn.partialy.pm.localmedia.LocalMediaCandidate
import cn.partialy.pm.localmedia.LocalMediaMatchScheduler
import cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
import cn.partialy.pm.localmedia.LocalMediaMatcher
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.validMatch
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal object LocalMediaMatchConfirmSheet {
    fun show(
        activity: ComponentActivity,
        row: LocalMediaTaskRow,
        initial: List<LocalMediaCandidate>,
        store: LocalMediaMatchTaskStore,
        scheduler: LocalMediaMatchScheduler,
        search: SongSearchRepository,
        lyrics: LyricRepository,
        onChanged: () -> Unit,
    ): Dialog? {
        val target = row.track?.song ?: return null
        val item = row.item
        val dialog = PmBottomSheet.createDialog(activity)
        val b = BottomSheetLocalMediaMatchConfirmBinding.inflate(activity.layoutInflater)
        dialog.setContentView(b.root)
        PmBottomSheet.bindIme(
            dialog = dialog,
            contentRoot = b.root,
            mode = PmImeWindowMode.SHEET_INTERNAL_COMPRESS,
            maxHeightFraction = 0.90f,
            alwaysHiddenOnShow = true,
        )
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.90f)
            PmMessage.register(dialog)
        }

        b.targetTitle.text = "${target.name} · ${target.artist}"
        b.targetMeta.text = "本地时长 ${duration(target.durationMs)} · 请核对歌手、时长与歌曲版本"

        // 预览按钮无涟漪圆角底 + 轻缩放反馈
        val density = activity.resources.displayMetrics.density
        val secondaryBg = ContextCompat.getColor(activity, R.color.pm_sheet_secondary_button_bg)
        fun pillBg() = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(secondaryBg)
        }
        b.previewLyricButton.background = pillBg()
        b.previewCoverButton.background = pillBg()
        AnchoredPressHelper.attach(b.previewLyricButton, pressedScale = 0.96f, pressedAlpha = 0.84f) {
            if (b.previewLyricButton.isEnabled) 1f else 0.45f
        }
        AnchoredPressHelper.attach(b.previewCoverButton, pressedScale = 0.96f, pressedAlpha = 0.84f) {
            if (b.previewCoverButton.isEnabled) 1f else 0.45f
        }
        AnchoredPressHelper.attach(b.clearSearchButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(b.searchButton, pressedScale = 0.94f, pressedAlpha = 0.78f) {
            if (b.searchButton.isEnabled) 1f else 0.45f
        }
        AnchoredPressHelper.attach(b.skipButton, pressedScale = 0.96f, pressedAlpha = 0.85f) {
            if (b.skipButton.isEnabled) 1f else 0.55f
        }
        AnchoredPressHelper.attach(b.confirmButton, pressedScale = 0.96f, pressedAlpha = 0.88f) {
            if (b.confirmButton.isEnabled) 1f else 0.55f
        }

        var candidates = initial
        var selected: LocalMediaCandidate? = null
        var busy = false
        var networkJob: Job? = null
        lateinit var updateState: () -> Unit

        val lyricCheck = PmCheckboxRowState(
            binding = b.checkApplyLyric,
            title = "补全歌词",
            initialChecked = !item.lyric.done,
            onToggle = { updateState() },
        ).apply { setVisible(!item.lyric.done) }

        val coverCheck = PmCheckboxRowState(
            binding = b.checkApplyCover,
            title = "补全封面",
            initialChecked = !item.cover.done,
            onToggle = { updateState() },
        ).apply { setVisible(!item.cover.done) }

        b.applyChecksCard.isVisible = !item.lyric.done || !item.cover.done

        fun setLoading(value: Boolean) {
            busy = value
            b.loadingView.isVisible = value
            if (value) b.loadingView.start() else b.loadingView.pauseAnimation()
        }

        updateState = {
            val hasApplyTarget = (!item.lyric.done && lyricCheck.isChecked) || (!item.cover.done && coverCheck.isChecked)
            b.confirmButton.isEnabled = !busy && selected != null && hasApplyTarget
            b.confirmButton.alpha = if (b.confirmButton.isEnabled) 1f else 0.55f
            b.skipButton.isEnabled = !busy
            b.skipButton.alpha = if (b.skipButton.isEnabled) 1f else 0.55f
            b.searchButton.isEnabled = !busy
            b.searchButton.alpha = if (b.searchButton.isEnabled) 1f else 0.45f
            b.previewLyricButton.isEnabled = !busy && selected != null
            b.previewLyricButton.alpha = if (b.previewLyricButton.isEnabled) 1f else 0.45f
            b.previewCoverButton.isEnabled = !busy && selected?.song?.coverUrl?.isNotBlank() == true
            b.previewCoverButton.alpha = if (b.previewCoverButton.isEnabled) 1f else 0.45f
            b.selectedSummary.text = selected?.let {
                "已选：${it.song.name} · ${it.song.artist} · ${duration(it.song.durationMs)}"
            } ?: "请选择正确的候选歌曲"
        }

        val selectedBgColor = ContextCompat.getColor(activity, R.color.pm_batch_row_selected_bg)
        val rowRadiusPx = 14f * density

        fun renderCandidates() {
            b.candidateList.removeAllViews()
            b.emptyCandidates.isVisible = candidates.isEmpty()
            candidates.forEach { candidate ->
                val rowBinding = ItemPmBatchSongBinding.inflate(activity.layoutInflater, b.candidateList, false)
                val song = candidate.song
                val isSelected = selected?.song?.id == song.id && selected?.song?.type == song.type
                rowBinding.titleTextView.text = song.name
                rowBinding.subtitleTextView.text = "${song.artist} · ${duration(song.durationMs)}"
                SongSourceTagBinder.bind(rowBinding.sourceTagView, song.type)
                rowBinding.trailingBadgeView.isVisible = true
                rowBinding.trailingBadgeView.text =
                    if (candidate.score > 0) "${candidate.score.roundToInt()}分" else "人工搜索"
                rowBinding.coverImageView.load(
                    SongCoverUrl.getSongCover(song, SongCoverUrl.SIZE_MEDIUM).takeIf { it.isNotBlank() },
                ) {
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
                PmBatchSelectionController.bindCheckboxVisual(
                    box = rowBinding.checkboxBox,
                    tick = rowBinding.checkboxTick,
                    selected = isSelected,
                    enabled = !busy,
                )
                rowBinding.batchRowRoot.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = rowRadiusPx
                    setColor(if (isSelected) selectedBgColor else Color.TRANSPARENT)
                }
                AnchoredPressHelper.attach(rowBinding.batchRowRoot, pressedScale = 0.985f, pressedAlpha = 0.86f)
                rowBinding.batchRowRoot.setOnClickListener {
                    if (!busy) {
                        selected = candidate
                        renderCandidates()
                        updateState()
                    }
                }
                b.candidateList.addView(rowBinding.root)
            }
        }

        fun triggerSearch() {
            val keyword = b.searchInput.text?.toString()?.trim().orEmpty()
            if (keyword.isEmpty() || busy) return
            PmImeActions.hide(b.searchInput, clearFocus = true)
            setLoading(true)
            updateState()
            networkJob = activity.lifecycleScope.launch {
                try {
                    val results = withTimeoutOrNull(20_000) {
                        val available = search.availableSources()
                        val sources = listOf(SearchSource.KG, SearchSource.WY, SearchSource.QQ).filter { it in available }
                        check(sources.isNotEmpty())
                        sources.flatMap { source ->
                            runCatching {
                                search.page(source, keyword, 1, 20, preview = true, directOnly = true).rows
                            }.getOrElse { emptyList() }
                        }
                    } ?: error("timeout")
                    val ranked = LocalMediaMatcher().rank(target, results).associateBy { "${it.song.type.name}:${it.song.id}" }
                    val found = results.filter { it.playRef.isNotBlank() }
                        .distinctBy { "${it.source.name}:${it.playRef}" }
                        .sortedByDescending { ranked["${it.source.name}:${it.playRef}"]?.score ?: -1.0 }
                        .take(5)
                        .map {
                            ranked["${it.source.name}:${it.playRef}"] ?: LocalMediaCandidate(it.toSongInfo(), 0.0, false, null)
                        }
                    if (found.isEmpty()) {
                        PmMessage.info(activity, "未找到歌曲，已保留原候选")
                    } else if (withContext(Dispatchers.IO) { store.replacePendingCandidates(item.jobId, item.recordId, found) }) {
                        selected = null
                        candidates = found
                    } else {
                        PmMessage.warning(activity, "任务状态已变化，请刷新")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    PmMessage.warning(activity, "搜索失败，请重试")
                } finally {
                    setLoading(false)
                    renderCandidates()
                    updateState()
                }
            }
        }

        b.searchInput.setText(target.name)
        b.clearSearchButton.isVisible = target.name.isNotEmpty()
        b.searchInput.doAfterTextChanged {
            b.clearSearchButton.isVisible = !it.isNullOrEmpty()
        }
        b.clearSearchButton.setOnClickListener {
            b.searchInput.text?.clear()
            b.searchInput.requestFocus()
        }
        b.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                triggerSearch()
                true
            } else {
                false
            }
        }
        b.searchButton.setOnClickListener { triggerSearch() }

        b.previewLyricButton.setOnClickListener {
            val song = selected?.song ?: return@setOnClickListener
            if (busy) return@setOnClickListener
            setLoading(true)
            updateState()
            networkJob = activity.lifecycleScope.launch {
                try {
                    val raw = withTimeoutOrNull(20_000) { lyrics.fetchMatchCandidate(song, directOnly = true) }
                    val content = raw?.let(::validMatch)
                    if (dialog.isShowing) {
                        val lines = content?.lines?.joinToString("\n") { it.lineText }.orEmpty()
                        PmMinimalDialog.show(
                            context = activity,
                            title = if (content?.hasWordTiming == true) "逐字歌词预览" else "歌词预览",
                            message = lines.ifBlank { "暂无有效歌词" },
                            singleButton = true,
                            messageMaxHeightDp = 320,
                            messageGravity = Gravity.START,
                            messageSelectable = true,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    PmMessage.warning(activity, "歌词预览加载失败")
                } finally {
                    setLoading(false)
                    updateState()
                }
            }
        }

        // 复用全站通用多图预览弹窗，移除嵌套封面预览子 Sheet
        b.previewCoverButton.setOnClickListener {
            val song = selected?.song ?: return@setOnClickListener
            val coverUrl = SongCoverUrl.getSongCover(song, SongCoverUrl.SIZE_PLAYER)
            if (coverUrl.isBlank()) return@setOnClickListener
            ImagePreviewDialog.showSingle(
                context = activity,
                data = coverUrl,
                title = song.name.ifBlank { "封面预览" },
                placeholderRes = R.drawable.default_music_cover,
                errorRes = R.drawable.default_music_cover,
            )
        }

        b.skipButton.setOnClickListener {
            if (busy) return@setOnClickListener
            PmMinimalDialog.show(
                context = activity,
                title = "跳过匹配",
                message = "保留已完成的词图，跳过本次待确认资源。",
                confirmText = "跳过",
                onConfirm = {
                    activity.lifecycleScope.launch {
                        if (scheduler.skipConfirmation(item.jobId, item.recordId)) {
                            dialog.dismiss()
                            onChanged()
                        } else {
                            PmMessage.warning(activity, "歌曲状态已变化，请刷新")
                        }
                    }
                },
            )
        }

        b.confirmButton.setOnClickListener {
            val candidate = selected ?: return@setOnClickListener
            if (busy) return@setOnClickListener
            setLoading(true)
            updateState()
            networkJob = activity.lifecycleScope.launch {
                try {
                    val ok = scheduler.confirm(
                        item.jobId,
                        item.recordId,
                        candidate.song.type.name,
                        candidate.song.id,
                        !item.lyric.done && lyricCheck.isChecked,
                        !item.cover.done && coverCheck.isChecked,
                    )
                    if (ok) {
                        dialog.dismiss()
                        onChanged()
                    } else {
                        PmMessage.warning(activity, "请等待当前活动任务结束后再确认")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    PmMessage.warning(activity, "确认失败，请重试")
                } finally {
                    setLoading(false)
                    updateState()
                }
            }
        }

        dialog.setOnDismissListener {
            networkJob?.cancel()
            PmMessage.unregister(dialog)
        }

        renderCandidates()
        updateState()
        dialog.show()
        return dialog
    }

    private fun duration(ms: Long?): String = ms?.takeIf { it > 0 }?.let {
        "%d:%02d".format(it / 60000, (it / 1000) % 60)
    } ?: "未知"
}
