package cn.partialy.pm.ui.discover.nativeui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.R
import cn.partialy.pm.announcement.AnnouncementBlock
import cn.partialy.pm.announcement.AnnouncementContent
import cn.partialy.pm.download.quota.SongDownloadQuotaRepository
import cn.partialy.pm.download.quota.SongDownloadQuotaSnapshot
import cn.partialy.pm.listening.ListeningSummary
import cn.partialy.pm.listening.ListeningTrackStatDto
import cn.partialy.pm.model.AnnouncementItem
import cn.partialy.pm.model.DiscoverNativeDefaults
import cn.partialy.pm.model.DiscoverNativeLayoutDto
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.api.MusicContributionLeaderboard
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.checkin.CheckinRepository
import cn.partialy.pm.network.checkin.CheckinStatusDto
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.cookie.MusicCredentialContributionRepository
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.repository.SystemRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.ui.discover.DiscoverNativeRepository
import cn.partialy.pm.ui.search.SearchDiscoverySampler
import cn.partialy.pm.ui.search.SearchHotItem
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import javax.inject.Inject

data class DiscoverNewSongItem(
    val song: SongInfo,
    val sourceKey: String,
    val sourceLabel: String,
)

data class DiscoverNativeUiState(
    val layout: DiscoverNativeLayoutDto = DiscoverNativeDefaults.createDefaultLayout(),
    val loggedIn: Boolean = false,
    val checkinStatus: CheckinStatusDto? = null,
    val checkinSubmitting: Boolean = false,
    val quota: SongDownloadQuotaSnapshot? = null,
    val fireflyLeaderboard: MusicContributionLeaderboard? = null,
    val listeningSummary: ListeningSummary? = null,
    val listeningTracks: List<ListeningTrackStatDto> = emptyList(),
    val hotKeywords: List<SearchHotItem> = emptyList(),
    val newSongs: List<DiscoverNewSongItem> = emptyList(),
    val selectedNewSongSource: String = "all",
    val expandedFaqId: String? = null,
    val announcements: List<AnnouncementItem> = emptyList(),
    val refreshing: Boolean = false,
    val badgeRefreshEpoch: Long = 0L,
)

@HiltViewModel
class DiscoverNativeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val discoverRepository: DiscoverNativeRepository,
    private val checkinRepository: CheckinRepository,
    private val quotaRepository: SongDownloadQuotaRepository,
    private val contributionRepository: MusicCredentialContributionRepository,
    private val configManager: ConfigManager,
    private val systemApi: SystemApiService,
    private val systemRepository: SystemRepository,
    private val kgRepository: KgRepository,
    private val wyRepository: WyRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        DiscoverNativeUiState(
            layout = discoverRepository.readCachedLayout(),
            loggedIn = AccountSessionStore.read(context).loggedIn,
        ),
    )
    val uiState: StateFlow<DiscoverNativeUiState> = _uiState.asStateFlow()

    init {
        refreshAll(initial = true)
    }

    fun refreshAll(initial: Boolean = false) {
        viewModelScope.launch {
            val session = AccountSessionStore.read(context)
            _uiState.update {
                it.copy(
                    refreshing = !initial,
                    loggedIn = session.loggedIn,
                )
            }

            supervisorScope {
                val layoutJob = async { discoverRepository.refreshLayout() }
                val checkinJob = async {
                    runCatching { checkinRepository.getStatus() }
                }
                val quotaJob = async {
                    runCatching { quotaRepository.queryCurrentQuota() }
                }
                val fireflyJob = async {
                    runCatching {
                        contributionRepository.publicLeaderboard()?.let { lb ->
                            lb.copy(
                                list = lb.list.map { rank ->
                                    rank.copy(
                                        avatarUrl = rank.avatarUrl?.takeIf { it.isNotBlank() }?.let { configManager.resolveSystemUrl(it) },
                                    )
                                },
                            )
                        }
                    }
                }
                val listeningJob = async {
                    if (!session.loggedIn) {
                        Result.success(null to emptyList<ListeningTrackStatDto>())
                    } else {
                        runCatching {
                            val auth = "Bearer ${session.token}"
                            val summary = systemApi.getListeningSummary(auth).data
                            val tracks = systemApi.getListeningTracks(auth, limit = 12).data?.list.orEmpty()
                            summary to tracks
                        }
                    }
                }
                val hotJob = async {
                    if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.SEARCH)) {
                        Result.success(emptyList())
                    } else {
                        runCatching {
                            val resp = kgRepository.getHotSongs().getOrThrow()
                            SearchDiscoverySampler.flattenPool(resp.list).take(12)
                        }
                    }
                }
                val newSongsJob = async {
                    runCatching { loadCrossSourceNewSongs() }
                }
                val announcementsJob = async {
                    runCatching {
                        val resp = systemRepository.getAnnouncements().getOrNull()
                        if (resp != null && resp.success && resp.code == 0) resp.data else emptyList()
                    }
                }

                val nextLayout = layoutJob.await().getOrNull()
                val nextCheckin = checkinJob.await().getOrNull()
                val nextQuota = quotaJob.await().getOrNull()
                val nextFirefly = fireflyJob.await().getOrNull()
                val nextListening = listeningJob.await().getOrNull()
                val nextHot = hotJob.await().getOrNull()
                val nextNewSongs = newSongsJob.await().getOrNull()
                val nextAnnouncements = announcementsJob.await().getOrNull()

                _uiState.update { cur ->
                    val finalLayout = nextLayout ?: cur.layout
                    val defaultFaqId = cur.expandedFaqId
                        ?: finalLayout.faqs.firstOrNull()?.id
                    cur.copy(
                        layout = finalLayout,
                        checkinStatus = nextCheckin ?: cur.checkinStatus,
                        quota = nextQuota ?: cur.quota,
                        fireflyLeaderboard = nextFirefly ?: cur.fireflyLeaderboard,
                        listeningSummary = if (session.loggedIn) nextListening?.first ?: cur.listeningSummary else null,
                        listeningTracks = if (session.loggedIn) nextListening?.second ?: cur.listeningTracks else emptyList(),
                        hotKeywords = nextHot ?: cur.hotKeywords,
                        newSongs = nextNewSongs ?: cur.newSongs,
                        expandedFaqId = defaultFaqId,
                        announcements = nextAnnouncements?.takeIf { it.isNotEmpty() } ?: cur.announcements,
                        refreshing = false,
                        badgeRefreshEpoch = System.currentTimeMillis(),
                    )
                }
            }
        }
    }

    private suspend fun loadCrossSourceNewSongs(): List<DiscoverNewSongItem> = supervisorScope {
        val wyDeferred = async {
            if (!MusicSourceRuntime.can(SongType.WY, MusicCapability.PLAY)) {
                emptyList()
            } else {
                wyRepository.getRecommendNewSongs(12).getOrNull().orEmpty().take(NEW_SONGS_PER_SOURCE_LIMIT).map { info ->
                    DiscoverNewSongItem(
                        song = info.convertToSongInfo(),
                        sourceKey = "wy",
                        sourceLabel = "WY",
                    )
                }
            }
        }
        val kgDeferred = async {
            if (!MusicSourceRuntime.can(SongType.KG, MusicCapability.PLAY)) {
                emptyList()
            } else {
                kgRepository.getNewSongs().getOrNull().orEmpty().take(NEW_SONGS_PER_SOURCE_LIMIT).map { info ->
                    val artist = info.author_name?.trim()?.takeIf { it.isNotBlank() }
                        ?: info.authors.orEmpty()
                            .joinToString(" / ") { it.author_name.trim() }
                            .ifBlank { "未知歌手" }
                    val rawCover = sequenceOf(
                        info.sizable_cover,
                        info.album_sizable_cover,
                        info.trans_param?.union_cover,
                    ).firstOrNull { !it.isNullOrBlank() }.orEmpty().replace("{size}", "400")
                    val durationMs = if (info.timelength > 6000L) info.timelength else info.timelength * 1000L
                    DiscoverNewSongItem(
                        song = SongInfo(
                            id = info.hash,
                            type = SongType.KG,
                            name = info.songname,
                            artist = artist,
                            album = info.album_name.orEmpty(),
                            duration = durationMs.toInt(),
                            coverUrl = rawCover,
                        ),
                        sourceKey = "kg",
                        sourceLabel = "KG",
                    )
                }
            }
        }
        val wyList = wyDeferred.await()
        val kgList = kgDeferred.await()
        val merged = ArrayList<DiscoverNewSongItem>(wyList.size + kgList.size)
        val max = maxOf(wyList.size, kgList.size)
        for (i in 0 until max) {
            if (i < wyList.size) merged.add(wyList[i])
            if (i < kgList.size) merged.add(kgList[i])
        }
        merged
    }

    fun performCheckin(onSuccess: (String) -> Unit, onError: (String) -> Unit) {
        if (_uiState.value.checkinSubmitting) return
        viewModelScope.launch {
            _uiState.update { it.copy(checkinSubmitting = true) }
            val result = runCatching { checkinRepository.submitCheckin() }
            result.fold(
                onSuccess = { data ->
                    val latestStatus = runCatching { checkinRepository.getStatus() }.getOrNull()
                    val latestQuota = runCatching { quotaRepository.queryCurrentQuota() }.getOrNull()
                    _uiState.update { cur ->
                        cur.copy(
                            checkinSubmitting = false,
                            checkinStatus = latestStatus ?: cur.checkinStatus?.copy(
                                checkedInToday = true,
                                currentStreak = data.currentStreak,
                                totalDays = data.totalDays,
                                extraRemaining = data.extraRemaining,
                            ),
                            quota = latestQuota ?: cur.quota,
                        )
                    }
                    val rewardLabel = data.reward?.label ?: data.todayReward?.label
                    val msg = if (!rewardLabel.isNullOrBlank()) {
                        "签到成功，已获得 $rewardLabel"
                    } else {
                        "签到成功！连签 ${data.currentStreak} 天"
                    }
                    onSuccess(msg)
                },
                onFailure = { err ->
                    _uiState.update { it.copy(checkinSubmitting = false) }
                    onError(err.message?.takeIf { it.isNotBlank() } ?: "签到失败，请稍后重试")
                },
            )
        }
    }

    fun selectNewSongSource(sourceKey: String) {
        _uiState.update { it.copy(selectedNewSongSource = sourceKey) }
    }

    fun toggleFaq(faqId: String) {
        _uiState.update { cur ->
            cur.copy(expandedFaqId = if (cur.expandedFaqId == faqId) null else faqId)
        }
    }

    fun onAccountChanged() {
        val loggedIn = AccountSessionStore.read(context).loggedIn
        if (!loggedIn) {
            _uiState.update {
                it.copy(
                    loggedIn = false,
                    checkinStatus = null,
                    listeningSummary = null,
                    listeningTracks = emptyList(),
                )
            }
        }
        refreshAll(initial = true)
    }

    suspend fun resolveAnnouncementItem(notice: DiscoverNoticeDto): AnnouncementItem {
        val sourceId = notice.sourceAnnouncementId?.trim()?.takeIf { it.isNotBlank() }
        if (sourceId != null) {
            val cached = _uiState.value.announcements.firstOrNull { it.id == sourceId }
            if (cached != null) return cached
            val fetched = runCatching {
                val resp = systemRepository.getAnnouncements().getOrNull()
                if (resp != null && resp.success && resp.code == 0) resp.data else emptyList()
            }.getOrDefault(emptyList())
            if (fetched.isNotEmpty()) {
                _uiState.update { it.copy(announcements = fetched) }
                fetched.firstOrNull { it.id == sourceId }?.let { return it }
            }
        }
        return AnnouncementItem(
            id = sourceId ?: notice.id,
            content = AnnouncementContent(
                schemaVersion = 2,
                blocks = listOf(AnnouncementBlock.Text(text = notice.title)),
            ),
            time = "",
            publisher = notice.badge.ifBlank { "官方公告" },
            confirmText = context.getString(R.string.announcement_confirm_default),
            showGotoButton = notice.action != null,
            gotoAction = notice.action,
        )
    }

    fun recomputeBadges() {
        _uiState.update { it.copy(badgeRefreshEpoch = System.currentTimeMillis()) }
    }

    private companion object {
        const val NEW_SONGS_PER_SOURCE_LIMIT = 8
    }
}
