package cn.partialy.pm.ui.player.controller

import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.View
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.updatePadding
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricContent
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.LyricParser
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.ONLINE_MANUAL_LYRIC_SOURCE
import cn.partialy.pm.lyric.PlaybackLyricParser
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.lyricmatch.LocalLyricMatchBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.AccompanistLyricsHost
import cn.partialy.pm.ui.player.CompactLyricRules
import cn.partialy.pm.ui.player.CompactLyricsView
import cn.partialy.pm.ui.player.KaraokeLyricsView
import cn.partialy.pm.ui.player.LyricRow
import cn.partialy.pm.ui.player.LyricSettingsScope
import cn.partialy.pm.ui.player.LyricsAdapter
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.PlayerLyricsRecyclerView
import cn.partialy.pm.ui.player.PlayerPagesController
import cn.partialy.pm.ui.player.SecondaryLyricToggleView
import cn.partialy.pm.ui.player.lyricstyle.KaraokeOutroRules
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectConfigRepository
import cn.partialy.pm.ui.player.lyricstyle.LyricEffectStyleId
import cn.partialy.pm.utils.LyricDisplayPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

internal data class PlayerLyricsViews(
    val lyricsRecyclerView: PlayerLyricsRecyclerView,
    val karaokeLyricsView: KaraokeLyricsView,
    val accompanistLyrics: ComposeView,
    val accompanistLyricsHost: AccompanistLyricsHost,
    val lyricCenterSeekOverlay: View,
    val lyricCenterSeekTimeText: TextView,
    val secondaryLyricToggle: SecondaryLyricToggleView,
    val findLyricButton: View,
    val compactLyrics: CompactLyricsView? = null,
    val listenTogetherChip: View? = null,
)

internal fun formatPlayerTime(milliseconds: Long): String {
    val safe = milliseconds.coerceAtLeast(0L)
    val seconds = safe / 1000
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60
    return String.format(Locale.ROOT, "%02d:%02d", minutes, remainingSeconds)
}

/**
 * 播放页歌词控制器：负责歌词按需加载、三套渲染器切换、中线浏览 Seek、一起听顶部避让及本地手动歌词匹配。
 */
internal class PlayerLyricsController(
    private val activity: ComponentActivity,
    private val views: PlayerLyricsViews,
    private val musicController: MusicController,
    private val listenTogetherManager: ListenTogetherManager,
    private val lyricRepository: LyricRepository,
    private val localLyricMatches: LocalLyricMatchRepository,
    private val songSearch: SongSearchRepository,
    private val configManager: ConfigManager,
    private val scope: LifecycleCoroutineScope = activity.lifecycleScope,
    private val lyricScope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
) {
    constructor(
        activity: ComponentActivity,
        binding: ActivityPlayerBinding,
        pages: PlayerPagesController,
        musicController: MusicController,
        listenTogetherManager: ListenTogetherManager,
        lyricRepository: LyricRepository,
        localLyricMatches: LocalLyricMatchRepository,
        songSearch: SongSearchRepository,
        configManager: ConfigManager,
        scope: LifecycleCoroutineScope = activity.lifecycleScope,
        lyricScope: LyricSettingsScope = LyricSettingsScope.CLASSIC,
    ) : this(
        activity = activity,
        views = PlayerLyricsViews(
            lyricsRecyclerView = pages.lyrics.lyricsRecyclerView,
            karaokeLyricsView = pages.lyrics.karaokeLyricsView,
            accompanistLyrics = pages.lyrics.accompanistLyrics,
            accompanistLyricsHost = pages.accompanistLyrics,
            lyricCenterSeekOverlay = pages.lyrics.lyricCenterSeekOverlay,
            lyricCenterSeekTimeText = pages.lyrics.lyricCenterSeekTimeText,
            secondaryLyricToggle = pages.lyrics.secondaryLyricToggle,
            findLyricButton = pages.lyrics.findLyricButton,
            compactLyrics = pages.cover.compactLyrics,
            listenTogetherChip = binding.listenTogetherChip,
        ),
        musicController = musicController,
        listenTogetherManager = listenTogetherManager,
        lyricRepository = lyricRepository,
        localLyricMatches = localLyricMatches,
        songSearch = songSearch,
        configManager = configManager,
        scope = scope,
        lyricScope = lyricScope,
    )
    private data class LyricLoadKey(
        val songKey: String,
        val playbackRound: Long,
        val matchVersion: Long,
        val available: Boolean,
        val endpoint: String?,
        val sourceEndpoint: String?,
        val sourceFields: Map<String, String>?,
        val routeMode: String,
        val routeRevision: Long,
    )

    private lateinit var lyricsAdapter: LyricsAdapter
    private val fontListener: (ActiveLyricTypeface) -> Unit = {
        if (::lyricsAdapter.isInitialized) {
            lyricsAdapter.notifyDataSetChanged()
        }
    }
    private var lyricRows: List<LyricRow> = emptyList()
    private var lyricContent: LyricContent = LyricContent.noLyrics()
    private var lyricStyleId = LyricEffectStyleId.DEFAULT
    private var lyricCurrentIndex: Int = -1
    private var lastUserLyricScrollAtMs: Long = 0L
    private var lyricScrollState: Int = RecyclerView.SCROLL_STATE_IDLE
    private var lyricCenterSeekIndex: Int = -1
    private var lyricLoadJob: Job? = null
    private var parserPickerJob: Job? = null
    private var defaultLyric: LyricContent? = null
    private var lyricRequestRevision = 0L
    private var lyricLoading = true
    private var hasStoredMatch = false
    private var displayedLyricSongKey: String? = null
    private var lyricLoadKey: LyricLoadKey? = null
    private var lyricMatchSheet: LocalLyricMatchBottomSheet? = null
    private var karaokeBasePaddingTop: Int = -1
    private var karaokeBasePaddingBottom: Int = -1

    /** 自动跟唱等代码触发的 [smoothScrollLyricsToCenter] 期间为 true，避免误显中线指示器。 */
    private var lyricsProgrammaticScrollInProgress: Boolean = false
    private val lyricSeekButtonHideRunnable = Runnable {
        updateLyricCenterSeekUi()
        if (SystemClock.elapsedRealtime() - lastUserLyricScrollAtMs >= 3_000 && lyricCurrentIndex >= 0) {
            smoothScrollLyricsToCenter(lyricCurrentIndex)
        }
    }

    fun setup() {
        lyricsAdapter = LyricsAdapter()
        lyricsAdapter.applyStyleFromPrefs(activity, lyricScope)
        LyricFontManager.getInstance(activity).addListener(fontListener)
        views.lyricCenterSeekOverlay.setOnClickListener {
            val idx = lyricCenterSeekIndex
            val rows = lyricRows
            if (idx < 0 || idx >= rows.size) return@setOnClickListener
            views.lyricsRecyclerView.removeCallbacks(lyricSeekButtonHideRunnable)
            views.lyricCenterSeekOverlay.visibility = View.GONE
            lastUserLyricScrollAtMs = SystemClock.elapsedRealtime()
            scope.launch {
                views.karaokeLyricsView.resumeAutoScroll()
                listenTogetherManager.requestSeek(rows[idx].startTime)
            }
        }
        views.karaokeLyricsView.onBrowseLineChanged = { idx ->
            lyricCenterSeekIndex = idx
            updateKaraokeCenterSeekUi()
        }
        views.karaokeLyricsView.onBrowseEnded = {
            if (views.karaokeLyricsView.visibility == View.VISIBLE) {
                views.lyricCenterSeekOverlay.visibility = View.GONE
                lyricCenterSeekIndex = -1
            }
        }
        views.secondaryLyricToggle.onSelectMode = { mode ->
            LyricDisplayPrefs.setSecondaryLyricMode(activity, mode, lyricScope)
            applyLyricDisplayMode()
            updateCompactLyrics(currentPlaybackPositionMs())
        }
        views.lyricsRecyclerView.apply {
            layoutManager = LinearLayoutManager(activity)
            adapter = lyricsAdapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                    super.onScrollStateChanged(recyclerView, newState)
                    lyricScrollState = newState
                    if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                        lastUserLyricScrollAtMs = SystemClock.elapsedRealtime()
                        lyricsProgrammaticScrollInProgress = false
                    }
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        lyricsProgrammaticScrollInProgress = false
                    }
                    updateLyricCenterSeekUi()
                }

                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    if (lyricsProgrammaticScrollInProgress) return
                    updateLyricCenterSeekUi()
                }
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                applyLyricsRecyclerVerticalPadding()
            }
        }

        views.findLyricButton.setOnClickListener { openLyricMatch() }
        scope.launch {
            combine(
                musicController.currentSong,
                musicController.lyricPlaybackRound,
                configManager.runtimeChanges,
                localLyricMatches.versions,
            ) { song, round, runtime, _ ->
                song to song?.let { buildLyricLoadKey(it, runtime, round) }
            }.collect { (song, key) -> refreshIfNeeded(song, key) }
        }
    }

    fun onStart() {
        if (::lyricsAdapter.isInitialized) {
            updateTime(currentPlaybackPositionMs())
        }
    }

    private fun refreshIfNeeded(song: SongInfo?, key: LyricLoadKey?) {
        val previousKey = lyricLoadKey
        if (key == previousKey && (key != null || lyricRequestRevision != 0L)) return
        val roundChanged = key?.playbackRound != previousKey?.playbackRound || key?.songKey != previousKey?.songKey
        lyricLoadKey = key
        if (song != null && song.type != SongType.LOCAL && key != null && previousKey != null &&
            key.songKey == previousKey.songKey && key.matchVersion != previousKey.matchVersion
        ) {
            parserPickerJob?.cancel()
            musicController.selectLyricParser(key.playbackRound, PlaybackLyricParser.DEFAULT)
        }
        if (roundChanged) {
            parserPickerJob?.cancel()
            val original = defaultLyric
            if (key != null && previousKey?.copy(playbackRound = key.playbackRound) == key &&
                original != null && lyricLoadJob?.isActive != true
            ) {
                submitLyrics(original)
                updateTime(currentPlaybackPositionMs())
                return
            }
            defaultLyric = null
        }
        reloadLyrics(song, key, showLoading = song != null && (roundChanged || !lyricContent.hasLyrics))
    }

    fun openLyricParserPicker(song: SongInfo) {
        val key = lyricLoadKey?.takeIf { it.songKey == songIdentityKey(song) && isCurrentPlayback(it) } ?: return
        parserPickerJob?.cancel()
        parserPickerJob = activity.lifecycleScope.launch {
            val parsers = PlaybackLyricParser.entries
            val canReparse = defaultLyric?.let { it.rawLyric?.text.orEmpty().isNotBlank() || it.rawText.isNotBlank() } == true
            val selected = showSettingsOptionPicker(
                context = activity,
                title = activity.getString(R.string.player_lyric_parser),
                options = parsers.map { parser ->
                    val label = when (parser) {
                        PlaybackLyricParser.DEFAULT -> R.string.player_lyric_parser_default
                        PlaybackLyricParser.KG -> R.string.player_lyric_parser_kg
                        PlaybackLyricParser.WY -> R.string.player_lyric_parser_wy
                        PlaybackLyricParser.QQ -> R.string.player_lyric_parser_qq
                    }
                    SettingsOption(parser.name, activity.getString(label), enabled = parser == PlaybackLyricParser.DEFAULT || canReparse)
                },
                selectedIndex = parsers.indexOf(musicController.lyricParserFor(key.playbackRound)),
            ) ?: return@launch
            val original = defaultLyric ?: return@launch
            val revision = lyricRequestRevision
            if (!isCurrentPlayback(key) || lyricLoadJob?.isActive == true) return@launch
            val parser = PlaybackLyricParser.valueOf(selected.id)
            val result = withContext(Dispatchers.Default) { parser.reparse(original) }
            if (!isCurrentPlayback(key) || revision != lyricRequestRevision) return@launch
            if (result == null) {
                PmMessage.warning(activity, R.string.player_lyric_parser_failed)
                return@launch
            }
            musicController.selectLyricParser(key.playbackRound, parser)
            submitLyrics(result)
            updateTime(currentPlaybackPositionMs())
        }
    }

    fun onLyricSettingsChanged() {
        if (::lyricsAdapter.isInitialized) {
            lyricsAdapter.applyStyleFromPrefs(activity, lyricScope)
        }
        applyLyricDisplayMode()
        updateCompactLyrics(currentPlaybackPositionMs())
    }

    fun applyListenTogetherSpacing() {
        views.lyricsRecyclerView.post { applyLyricsRecyclerVerticalPadding() }
        applyKaraokeListenTogetherPadding()
        views.accompanistLyrics.updatePadding(top = dp(12) + listenTogetherLyricTopOffsetPx())
    }

    fun hasLyricMatch(song: SongInfo): Boolean =
        hasStoredMatch && displayedLyricSongKey == songIdentityKey(song)

    fun openLyricMatch(song: SongInfo? = musicController.currentSong.value) {
        if (song == null || !song.availableForPlayback ||
            musicController.currentSong.value?.let(::songIdentityKey) != songIdentityKey(song)
        ) {
            return
        }
        if (configManager.isLocalMode() || songSearch.lyricSources().isEmpty()) {
            PmMessage.warning(
                activity,
                if (configManager.isLocalMode()) R.string.lyric_match_offline else R.string.lyric_match_no_sources,
            )
            return
        }
        lyricMatchSheet?.dismiss()
        lyricMatchSheet = LocalLyricMatchBottomSheet.show(
            activity = activity,
            target = song,
            songSearch = songSearch,
            lyricRepository = lyricRepository,
            localLyricMatches = localLyricMatches,
            musicController = musicController,
            configManager = configManager,
        )
    }

    fun removeLyricMatch(song: SongInfo) {
        val isLocal = song.type == SongType.LOCAL
        val action = if (isLocal) R.string.lyric_match_remove else R.string.lyric_match_restore_original
        PmMinimalDialog.show(
            activity,
            title = activity.getString(action),
            message = activity.getString(if (isLocal) R.string.lyric_match_remove_message else R.string.lyric_match_restore_message),
            cancelText = activity.getString(R.string.lyric_match_cancel),
            confirmText = activity.getString(action),
            onConfirm = {
                if (musicController.currentSong.value?.let(::songIdentityKey) == songIdentityKey(song)) {
                    activity.lifecycleScope.launch {
                        try {
                            localLyricMatches.remove(song)
                            PmMessage.success(activity, if (isLocal) R.string.lyric_match_removed else R.string.lyric_match_restored)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            PmMessage.error(activity, R.string.lyric_match_save_failed)
                        }
                    }
                }
            },
        )
    }

    fun updateTime(currentTime: Long) {
        updateCompactLyrics(currentTime)
        if (views.accompanistLyrics.visibility == View.VISIBLE) {
            if (!musicController.isPlaying.value) views.accompanistLyricsHost.updatePosition(currentTime)
            return
        }
        val rows = lyricRows
        if (rows.isEmpty()) return
        val current = LyricParser.findCurrentLine(rows, currentTime) ?: return
        updateKaraokeLyricsView(currentTime, current.index)
        val idx = current.index
        if (idx == lyricCurrentIndex) return
        lyricCurrentIndex = idx
        lyricsAdapter.setCurrentIndex(idx)
        val sinceUser = SystemClock.elapsedRealtime() - lastUserLyricScrollAtMs
        if (sinceUser >= 3_000 && views.karaokeLyricsView.visibility != View.VISIBLE) {
            smoothScrollLyricsToCenter(idx)
        }
    }

    fun dismissDialogs() {
        parserPickerJob?.cancel()
        lyricMatchSheet?.dismiss()
        lyricMatchSheet = null
    }

    fun release() {
        LyricFontManager.getInstance(activity).removeListener(fontListener)
        views.lyricsRecyclerView.removeCallbacks(lyricSeekButtonHideRunnable)
        dismissDialogs()
        lyricLoadJob?.cancel()
        lyricLoadJob = null
    }

    private fun buildLyricLoadKey(song: SongInfo, runtime: ConfigManager.RuntimeBootstrapState, round: Long): LyricLoadKey {
        val available = song.type == SongType.LOCAL ||
            MusicSourceRuntime.can(song.type, MusicCapability.LYRICS, runtime, configManager.isLocalMode())
        val endpoint = when (song.type) {
            SongType.LOCAL -> null
            SongType.KG, SongType.KGL -> runtime.endpoints.kgBaseUrl
            SongType.WY -> runtime.endpoints.wyBaseUrl
            SongType.CLOUD -> runtime.endpoints.proxyBaseUrl
            else -> runtime.endpoints.msBaseUrl
        }
        val sourceEndpoint = if (song.type == SongType.LOCAL) {
            null
        } else {
            runtime.musicSources?.sources?.get(song.type.toCanonicalSource())?.serviceBaseUrl
        }
        val ticket = cn.partialy.pm.network.config.MusicApiRoutePolicy.ticket(runtime.musicSources)
        return LyricLoadKey(
            songKey = songIdentityKey(song),
            playbackRound = round,
            matchVersion = localLyricMatches.version(song),
            available = available,
            endpoint = endpoint,
            sourceEndpoint = sourceEndpoint,
            sourceFields = song.musicServiceExtra,
            routeMode = ticket.mode,
            routeRevision = ticket.revision,
        )
    }

    private fun isCurrentPlayback(key: LyricLoadKey): Boolean =
        musicController.lyricPlaybackRound.value == key.playbackRound &&
            musicController.currentSong.value?.let(::songIdentityKey) == key.songKey

    private fun reloadLyrics(song: SongInfo?, key: LyricLoadKey?, showLoading: Boolean) {
        lyricLoadJob?.cancel()
        lyricLoadJob = null
        val revision = ++lyricRequestRevision
        if (song == null || key == null) {
            lyricLoading = false
            hasStoredMatch = false
            displayedLyricSongKey = null
            submitLyrics(LyricContent.noLyrics())
            return
        }
        if (showLoading) {
            lyricLoading = true
            hasStoredMatch = false
            displayedLyricSongKey = key.songKey
            submitLyrics(LyricContent.message(activity.getString(R.string.player_lyric_loading)))
        }
        lyricLoadJob = activity.lifecycleScope.launch {
            val loaded = lyricRepository.loadLyrics(song)
            val hasMatch = if (song.type == SongType.LOCAL) localLyricMatches.get(song) != null
                else loaded.source == ONLINE_MANUAL_LYRIC_SOURCE
            val parser = musicController.lyricParserFor(key.playbackRound)
            val parsed = if (parser == PlaybackLyricParser.DEFAULT) loaded
                else withContext(Dispatchers.Default) { parser.reparse(loaded) }
            ensureActive()
            if (revision == lyricRequestRevision && isCurrentPlayback(key)) {
                if (parsed == null) musicController.selectLyricParser(key.playbackRound, PlaybackLyricParser.DEFAULT)
                defaultLyric = loaded
                lyricLoading = false
                hasStoredMatch = hasMatch
                displayedLyricSongKey = key.songKey
                submitLyrics(parsed ?: loaded)
                updateTime(currentPlaybackPositionMs())
            }
        }
    }

    private fun submitLyrics(content: LyricContent) {
        val current = musicController.currentSong.value
        views.findLyricButton.visibility =
            if (!lyricLoading && !content.hasLyrics && current?.availableForPlayback == true) {
                View.VISIBLE
            } else {
                View.GONE
            }
        if (lyricRows.isNotEmpty() && lyricContent == content) return
        views.karaokeLyricsView.resetContent()
        lyricContent = content
        lyricRows = content.displayLines
        lyricCurrentIndex = if (lyricRows.isEmpty()) -1 else 0
        applyLyricDisplayMode()
        updateCompactLyrics(currentPlaybackPositionMs())
        lyricsAdapter.submitList(lyricRows) {
            lyricsAdapter.setCurrentIndex(lyricCurrentIndex)
            if (lyricCurrentIndex >= 0) {
                views.lyricsRecyclerView.post { smoothScrollLyricsToCenter(lyricCurrentIndex) }
            }
            views.lyricsRecyclerView.post { updateLyricCenterSeekUi() }
        }
    }

    /** 与 [smoothScrollLyricsToCenter] 使用同一竖直中线，取距中线最近的一行。 */
    private fun findLyricIndexAtCenter(): Int {
        val rv = views.lyricsRecyclerView
        val lm = rv.layoutManager as? LinearLayoutManager ?: return -1
        if (rv.height <= 0) return -1
        val parentCenter = rv.paddingTop + (rv.height - rv.paddingTop - rv.paddingBottom) / 2
        var bestPos = -1
        var bestDist = Int.MAX_VALUE
        val first = lm.findFirstVisibleItemPosition()
        val last = lm.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return -1
        for (i in first..last) {
            val child = lm.findViewByPosition(i) ?: continue
            val childCenter = (child.top + child.bottom) / 2
            val dist = abs(childCenter - parentCenter)
            if (dist < bestDist) {
                bestDist = dist
                bestPos = i
            }
        }
        return bestPos
    }

    private fun updateLyricCenterSeekUi() {
        val rv = views.lyricsRecyclerView
        rv.removeCallbacks(lyricSeekButtonHideRunnable)
        val overlay = views.lyricCenterSeekOverlay
        if (lyricStyleId == LyricEffectStyleId.ACCOMPANIST) {
            overlay.visibility = View.GONE
            return
        }
        if (views.karaokeLyricsView.visibility == View.VISIBLE) {
            updateKaraokeCenterSeekUi()
            return
        }
        if (lyricsProgrammaticScrollInProgress) {
            overlay.visibility = View.GONE
            return
        }
        lyricCenterSeekIndex = findLyricIndexAtCenter()
        val rows = lyricRows
        if (rows.isEmpty()) {
            overlay.visibility = View.GONE
            return
        }
        val since = SystemClock.elapsedRealtime() - lastUserLyricScrollAtMs
        val inBrowseWindow = since < 3_000
        val show =
            lyricScrollState == RecyclerView.SCROLL_STATE_DRAGGING ||
                lyricScrollState == RecyclerView.SCROLL_STATE_SETTLING ||
                (lyricScrollState == RecyclerView.SCROLL_STATE_IDLE && inBrowseWindow)
        val visible = show && lyricCenterSeekIndex >= 0
        overlay.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible && lyricCenterSeekIndex < rows.size) {
            views.lyricCenterSeekTimeText.text =
                formatPlayerTime(rows[lyricCenterSeekIndex].startTime)
        }
        if (show && lyricScrollState == RecyclerView.SCROLL_STATE_IDLE && inBrowseWindow) {
            val delay = (3_000 - since).coerceAtLeast(0L)
            rv.postDelayed(lyricSeekButtonHideRunnable, delay)
        }
    }

    private fun updateKaraokeCenterSeekUi() {
        val overlay = views.lyricCenterSeekOverlay
        val rows = lyricRows
        val idx = views.karaokeLyricsView.browsedLineIndex
        lyricCenterSeekIndex = idx
        if (lyricStyleId == LyricEffectStyleId.ACCOMPANIST ||
            views.karaokeLyricsView.visibility != View.VISIBLE || idx !in rows.indices
        ) {
            overlay.visibility = View.GONE
            return
        }
        views.lyricCenterSeekTimeText.text = formatPlayerTime(rows[idx].startTime)
        overlay.visibility = View.VISIBLE
    }

    private fun applyLyricsRecyclerVerticalPadding() {
        val rv = views.lyricsRecyclerView
        val h = rv.height
        if (h <= 0) return
        val bottomPad = h / 2
        val topPad = bottomPad + listenTogetherLyricTopOffsetPx()
        if (rv.paddingTop == topPad && rv.paddingBottom == bottomPad) return
        rv.updatePadding(top = topPad, bottom = bottomPad)
        if (lyricCurrentIndex >= 0) {
            rv.post {
                smoothScrollLyricsToCenter(lyricCurrentIndex)
                updateLyricCenterSeekUi()
            }
        }
    }

    private fun applyKaraokeListenTogetherPadding() {
        val view = views.karaokeLyricsView
        if (karaokeBasePaddingTop < 0) {
            karaokeBasePaddingTop = view.paddingTop
            karaokeBasePaddingBottom = view.paddingBottom
        }
        view.updatePadding(
            top = karaokeBasePaddingTop + listenTogetherLyricTopOffsetPx(),
            bottom = karaokeBasePaddingBottom,
        )
    }

    private fun listenTogetherLyricTopOffsetPx(): Int {
        val chip = views.listenTogetherChip ?: return 0
        if (listenTogetherManager.state.value.room == null) return 0
        val measuredChipHeight = chip.height
        return measuredChipHeight.takeIf { it > 0 } ?: dp(48)
    }

    private fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

    private fun smoothScrollLyricsToCenter(position: Int) {
        val lm = views.lyricsRecyclerView.layoutManager as? LinearLayoutManager ?: return
        if (views.lyricsRecyclerView.height <= 0) return
        val scroller = object : LinearSmoothScroller(activity) {
            override fun getVerticalSnapPreference(): Int = SNAP_TO_ANY

            override fun calculateSpeedPerPixel(displayMetrics: DisplayMetrics): Float =
                40f / displayMetrics.densityDpi

            override fun calculateTimeForScrolling(dx: Int): Int =
                super.calculateTimeForScrolling(dx).coerceAtLeast(240)

            override fun calculateDyToMakeVisible(view: View, snapPreference: Int): Int {
                val parentCenter =
                    (views.lyricsRecyclerView.paddingTop +
                        (views.lyricsRecyclerView.height -
                            views.lyricsRecyclerView.paddingTop -
                            views.lyricsRecyclerView.paddingBottom) / 2)
                val childCenter = (view.top + view.bottom) / 2
                return parentCenter - childCenter
            }
        }
        scroller.targetPosition = position
        lyricsProgrammaticScrollInProgress = true
        lm.startSmoothScroll(scroller)
    }

    private fun applyLyricDisplayMode() {
        val effectConfig = LyricEffectConfigRepository.read(activity, lyricScope)
        lyricStyleId = effectConfig.styleId
        val secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(activity, lyricScope)
        val effectiveSecondaryMode = lyricContent.resolveEffectiveSecondaryMode(secondaryMode)
        views.secondaryLyricToggle.bind(
            hasTranslation = lyricContent.hasTranslation,
            hasRomanization = lyricContent.hasRomanization,
            effectiveMode = effectiveSecondaryMode,
        )
        lyricsAdapter.setSecondaryMode(secondaryMode)

        val position = currentPlaybackPositionMs()
        val timedLyrics = lyricContent.lines.takeIf {
            lyricStyleId == LyricEffectStyleId.ACCOMPANIST &&
                lyricContent.hasLyrics && lyricContent.format != LyricFormat.NONE
        }
        views.accompanistLyricsHost.updatePosition(position)
        val usingAccompanist = views.accompanistLyricsHost.bind(
            timedLyrics,
            useWordTiming = timedLyrics != null && LyricDisplayPrefs.isUseWordLyricEnabled(activity, lyricScope),
            config = effectConfig.accompanist,
            secondaryMode = secondaryMode,
        )
        views.karaokeLyricsView.visibility = if (usingAccompanist) View.GONE else View.VISIBLE
        views.lyricsRecyclerView.visibility = View.GONE
        applyListenTogetherSpacing()
        views.lyricCenterSeekOverlay.visibility = View.GONE
        if (!usingAccompanist) updateKaraokeLyricsView(position)
    }

    private fun updateCompactLyrics(positionMs: Long) {
        val compact = views.compactLyrics ?: return
        compact.bind(
            lines = lyricRows,
            currentIndex = CompactLyricRules.currentIndex(lyricRows, positionMs),
            positionMs = positionMs,
            isPlaying = musicController.isPlaying.value,
            style = LyricDisplayPrefs.readStyle(activity, lyricScope),
            useWordTiming = LyricDisplayPrefs.isUseWordLyricEnabled(activity, lyricScope),
            secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(activity, lyricScope),
            particleDisperseEnabled = LyricDisplayPrefs.isCoverLyricParticleEnabled(activity, lyricScope),
        )
    }

    private fun updateKaraokeLyricsView(positionMs: Long, index: Int? = null) {
        if (views.karaokeLyricsView.visibility != View.VISIBLE) return
        val current = if (index != null) {
            LyricParser.findCurrentLine(lyricRows, positionMs)?.takeIf { it.index == index }
        } else {
            LyricParser.findCurrentLine(lyricRows, positionMs)
        } ?: return
        if (current.index != lyricCurrentIndex) {
            lyricCurrentIndex = current.index
            lyricsAdapter.setCurrentIndex(current.index)
        }
        val selectedEffect = LyricEffectConfigRepository.read(activity, lyricScope)
        val effectConfig = if (selectedEffect.styleId == LyricEffectStyleId.ACCOMPANIST) {
            selectedEffect.withStyle(LyricEffectStyleId.DEFAULT)
        } else {
            selectedEffect
        }
        val useWordTiming = LyricDisplayPrefs.isUseWordLyricEnabled(activity, lyricScope) && lyricContent.hasWordTiming
        val song = musicController.currentSong.value
        val durationMs = musicController.duration.value.takeIf { it > 0L }
            ?: ((song?.duration ?: 0) * 1_000L)
        val outroSpec = KaraokeOutroRules.build(
            lines = lyricRows,
            format = lyricContent.format,
            songDurationMs = durationMs,
            songName = song?.name,
            songArtist = song?.artist,
            enabled = LyricDisplayPrefs.isOutroEffectEnabled(activity, lyricScope),
        )
        views.karaokeLyricsView.bind(
            lines = lyricRows,
            currentIndex = current.index,
            positionMs = positionMs,
            style = LyricDisplayPrefs.readStyle(activity, lyricScope),
            isPlaying = musicController.isPlaying.value,
            effectConfig = effectConfig,
            useWordTiming = useWordTiming,
            secondaryMode = LyricDisplayPrefs.getSecondaryLyricMode(activity, lyricScope),
            interludeFormat = lyricContent.format,
            outroSpec = outroSpec,
        )
    }

    private fun currentPlaybackPositionMs(): Long =
        musicController.currentSmoothPositionMs()
}
