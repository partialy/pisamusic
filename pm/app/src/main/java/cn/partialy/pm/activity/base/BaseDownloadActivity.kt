package cn.partialy.pm.activity.base

import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.ui.message.PmMessage
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.SongCommentsActivity
import cn.partialy.pm.localmedia.LocalOnlineSongResolver
import cn.partialy.pm.download.task.DownloadEnqueueSummary
import cn.partialy.pm.download.task.DownloadQueueCoordinator
import cn.partialy.pm.network.repository.SongDownloadQualityRepository
import cn.partialy.pm.model.toPlaybackQualityKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.DownloadQualityResolution
import cn.partialy.pm.model.MusicQualityAccessPolicy
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.network.personalcloud.personalCloudPlatform
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.network.wy.WyRepository
import cn.partialy.pm.network.kw.KwRepository
import cn.partialy.pm.network.cloudmusic.CloudMusicRepository
import cn.partialy.pm.ui.dialog.readMusicQualityAccessState
import cn.partialy.pm.ui.dialog.showDownloadQualityConfirmDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongDownloadQuotaDialog
import cn.partialy.pm.ui.dialog.ShareBottomSheet
import cn.partialy.pm.ui.dialog.SongOnlineAction
import cn.partialy.pm.ui.message.MessageType
import cn.partialy.pm.ui.mine.planPlaylistBatchDownload
import cn.partialy.pm.ui.mine.playlistSongKey
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 界面仅选择音质并入队；网络、文件与回调归进程级协调器所有。 */
@AndroidEntryPoint
abstract class BaseDownloadActivity : BaseActivity() {
    @Inject lateinit var localOnlineSongs: LocalOnlineSongResolver
    @Inject lateinit var songDownloadQualityRepository: SongDownloadQualityRepository
    @Inject lateinit var kgRepository: KgRepository
    @Inject lateinit var wyRepository: WyRepository
    @Inject lateinit var kwRepository: KwRepository
    @Inject lateinit var cloudMusicRepository: CloudMusicRepository
    @Inject lateinit var downloadQueueCoordinator: DownloadQueueCoordinator
    @Inject lateinit var downloadConfigManager: ConfigManager
    @Inject lateinit var personalCloudRepository: cn.partialy.pm.network.personalcloud.PersonalCloudRepository
    private data class CloudSave(val song: SongInfo, val session: cn.partialy.pm.network.cookie.MusicSessionSnapshot)
    private var pendingCloudSave: CloudSave? = null
    private val cloudSaveLauncher = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val task = pendingCloudSave
        pendingCloudSave = null
        if (uri != null && task != null) lifecycleScope.launch {
            val result = personalCloudRepository.downloadTo(task.song, task.session, uri)
            if (result.isSuccess) PmMessage.success(this@BaseDownloadActivity, "云盘文件下载完成")
            else PmMessage.error(this@BaseDownloadActivity, "云盘文件下载失败，请检查登录或网络状态")
        }
    }
    private var downloadFlowActive = false
    private var groupedDownloadJob: Job? = null
    private var onlineActionJob: Job? = null

    override fun onStop() {
        // 页面不再可见时停止后续音质选择；已进入进程级队列的任务不受影响。
        groupedDownloadJob?.cancel()
        super.onStop()
    }

    /** 混合音源批量入队：每组单独选择音质，结束只汇总一次。 */
    fun startPlaylistBatchDownloadFlow(
        songs: List<SongInfo>,
        onHandled: (Set<String>) -> Unit = {},
        onFinished: () -> Unit = {},
    ) {
        if (songs.any { it.isPersonalCloud }) {
            PmMessage.warning(this, "个人云盘请逐首保存")
            onFinished(); return
        }
        if (downloadFlowActive) { onFinished(); return }
        downloadFlowActive = true
        groupedDownloadJob = lifecycleScope.launch {
            var enqueued = 0
            var skipped = 0
            var failed = 0
            var processed = 0
            var stoppedByUser = false
            val plan = planPlaylistBatchDownload(songs) { type -> MusicSourceRuntime.can(type, MusicCapability.DOWNLOAD) }
            try {
                val session = AccountSessionStore.read(this@BaseDownloadActivity)
                val maxBatchCount = downloadConfigManager.getBatchDownloadPolicy().resolveMaxCount(
                    loggedIn = session.loggedIn,
                    vipActive = session.vipActive,
                    vipLevel = session.user.vipLevel,
                )
                if (maxBatchCount == null) {
                    PmMessage.warning(this@BaseDownloadActivity, R.string.batch_download_login_required)
                    LoginActivity.start(this@BaseDownloadActivity)
                    return@launch
                }
                if (plan.validCount == 0) {
                    if (plan.localSkipped > 0 && plan.unavailableSkipped == 0) {
                        PmMessage.warning(this@BaseDownloadActivity, R.string.local_song_no_online_download)
                    } else {
                        PmMessage.warning(this@BaseDownloadActivity, R.string.playlist_batch_nothing_downloadable)
                    }
                    return@launch
                }
                if (plan.validCount > maxBatchCount) {
                    PmMessage.warning(
                        this@BaseDownloadActivity,
                        getString(R.string.batch_download_limit_exceeded, maxBatchCount),
                    )
                    return@launch
                }
                if (plan.validCount > 100 && !confirmPlaylistBatchSize(plan.validCount)) return@launch
                for (group in plan.groups) {
                    val first = group.first()
                    val selectedChoice = resolveDownloadQualityChoice(
                        songs = group,
                        subtitle = getString(R.string.download_queue_selection_count, group.size),
                        anchorSong = first,
                    )
                    if (selectedChoice == null) {
                        if (group.isNotEmpty() && !hasDownloadOptionsFor(first.type)) {
                            failed += group.size
                            processed += group.size
                            continue
                        }
                        stoppedByUser = true
                        break
                    }
                    try {
                        val summary = downloadQueueCoordinator.enqueue(group, selectedChoice)
                        if (summary.quotaExceeded != null) {
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isDestroyed && !isFinishing) {
                                SongDownloadQuotaDialog.show(this@BaseDownloadActivity, summary.quotaExceeded)
                            }
                            stoppedByUser = true
                            break
                        }
                        enqueued += summary.enqueuedKeys.size
                        skipped += summary.skippedKeys.size
                        failed += summary.failedKeys.size
                        val handled = summary.enqueuedKeys + summary.skippedKeys
                        onHandled(group.filter { "${it.type}:${it.id}" in handled }
                            .mapTo(linkedSetOf(), ::playlistSongKey))
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        failed += group.size
                    }
                    processed += group.size
                }
                if ((processed > 0 || plan.localSkipped > 0 || plan.unavailableSkipped > 0) &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isDestroyed && !isFinishing
                ) {
                    val summaryText = getString(R.string.playlist_batch_download_summary,
                        enqueued, skipped, failed, plan.localSkipped, plan.unavailableSkipped)
                    val remaining = (plan.validCount - processed).coerceAtLeast(0)
                    val message = if (stoppedByUser && remaining > 0) {
                        summaryText + getString(R.string.playlist_batch_download_canceled, remaining)
                    } else summaryText
                    PmMessage.show(this@BaseDownloadActivity,
                        if (failed > 0 || stoppedByUser || plan.unavailableSkipped > 0)
                            MessageType.WARNING else MessageType.SUCCESS,
                        message, 2000L, null)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } finally {
                groupedDownloadJob = null
                downloadFlowActive = false
                onFinished()
            }
        }
    }

    /** 先确认有效总数，再开始逐音源选音质；取消不会创建任何下载任务。 */
    private suspend fun confirmPlaylistBatchSize(count: Int): Boolean =
        suspendCancellableCoroutine { cont ->
            var confirmed = false
            val dialog = PmMinimalDialog.show(
                this,
                message = getString(R.string.online_batch_large_download, count),
                cancelText = getString(R.string.cancel),
                confirmText = getString(R.string.dialog_ok),
                onConfirm = {
                    confirmed = true
                    if (cont.isActive) cont.resume(true)
                },
            )
            dialog.setOnDismissListener {
                if (!confirmed && cont.isActive) cont.resume(false)
            }
            cont.invokeOnCancellation { dialog.dismiss() }
        }

    fun startSongDownloadFlow(songInfo: SongInfo) = onDownloadClick(songInfo)

    protected fun onDownloadClick(songInfo: SongInfo) = startSongsDownloadFlow(listOf(songInfo))

    internal suspend fun resolveOnlineSong(song: SongInfo): SongInfo? = try {
        localOnlineSongs.resolve(song)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    internal fun runOnlineSongAction(
        song: SongInfo,
        action: SongOnlineAction,
        expected: SongInfo? = null,
        isCurrent: () -> Boolean = { true },
    ) {
        onlineActionJob?.cancel()
        onlineActionJob = lifecycleScope.launch {
            val target = resolveOnlineSong(song)
            if (!isCurrent() || isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                return@launch
            }
            if (target == null || (expected != null && (expected.type != target.type || expected.id != target.id)) ||
                !action.isAvailable(target)
            ) {
                PmMessage.warning(this@BaseDownloadActivity, R.string.music_source_action_unavailable)
                return@launch
            }
            when (action) {
                SongOnlineAction.COMMENTS -> SongCommentsActivity.start(this@BaseDownloadActivity, target)
                SongOnlineAction.SHARE -> ShareBottomSheet.showSong(this@BaseDownloadActivity, target)
                SongOnlineAction.DOWNLOAD -> enqueueSongsWithQuality(
                    listOf(target), localFile = song.takeIf { it.type == SongType.LOCAL }, isCurrent = isCurrent,
                )
            }
        }
    }

    /** 同源歌曲批量只选一次音质；取消也会回调 onFinished。 */
    fun startSongsDownloadFlow(
        songs: List<SongInfo>,
        onResult: (DownloadEnqueueSummary) -> Unit = {},
        onFinished: () -> Unit = {},
    ) = enqueueSongsWithQuality(songs, onResult, onFinished)

    private fun enqueueSongsWithQuality(
        songs: List<SongInfo>,
        onResult: (DownloadEnqueueSummary) -> Unit = {},
        onFinished: () -> Unit = {},
        localFile: SongInfo? = null,
        isCurrent: () -> Boolean = { true },
    ) {
        if (songs.any { it.isPersonalCloud }) {
            if (songs.size != 1 || !songs.first().isPersonalCloud) {
                PmMessage.warning(this, "个人云盘请逐首保存")
                onFinished(); return
            }
            val song = songs.first()
            val platform = song.personalCloudPlatform
            if (platform == null || !MusicSourceRuntime.can(song.type, MusicCapability.DOWNLOAD) || !personalCloudRepository.isLoggedIn(platform)) {
                PmMessage.warning(this, "请先登录对应音乐账号")
                onFinished(); return
            }
            if (pendingCloudSave != null) { onFinished(); return }
            val session = personalCloudRepository.sessionSnapshot(platform)
            pendingCloudSave = CloudSave(song, session)
            lifecycleScope.launch {
                val link = personalCloudRepository.resolvePlayUrl(song).getOrNull()
                if (link == null || personalCloudRepository.sessionSnapshot(platform) != session) {
                    pendingCloudSave = null
                    PmMessage.error(this@BaseDownloadActivity, "云盘取链失败")
                } else {
                    val ext = link.ext?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) } ?: "mp3"
                    val name = (song.artist + " - " + song.name).replace(Regex("[\\\\/:*?\"<>|]"), "_").take(160)
                    pendingCloudSave = CloudSave(song, session)
                    cloudSaveLauncher.launch(name + "." + ext)
                }
                onFinished()
            }
            return
        }
        if (downloadFlowActive) { onFinished(); return }
        downloadFlowActive = true
        lifecycleScope.launch {
            try {
                val song = songs.firstOrNull() ?: return@launch
                if (song.type == SongType.LOCAL) {
                    PmMessage.warning(this@BaseDownloadActivity, R.string.local_song_no_online_download)
                    return@launch
                }
                if (songs.any { !MusicSourceRuntime.can(it.type, MusicCapability.DOWNLOAD) }) {
                    PmMessage.warning(this@BaseDownloadActivity, R.string.music_source_action_unavailable)
                    return@launch
                }
                if (songs.size == 1 && !song.playable) {
                    PmMessage.warning(this@BaseDownloadActivity, R.string.cloud_music_disabled_download)
                    return@launch
                }
                if (songs.size > 1) {
                    val session = AccountSessionStore.read(this@BaseDownloadActivity)
                    val maxBatchCount = downloadConfigManager.getBatchDownloadPolicy().resolveMaxCount(
                        loggedIn = session.loggedIn,
                        vipActive = session.vipActive,
                        vipLevel = session.user.vipLevel,
                    )
                    if (maxBatchCount == null) {
                        PmMessage.warning(this@BaseDownloadActivity, R.string.batch_download_login_required)
                        LoginActivity.start(this@BaseDownloadActivity)
                        return@launch
                    }
                    if (songs.size > maxBatchCount) {
                        PmMessage.warning(
                            this@BaseDownloadActivity,
                            getString(R.string.batch_download_limit_exceeded, maxBatchCount),
                        )
                        return@launch
                    }
                    if (songs.size > 100 && !confirmPlaylistBatchSize(songs.size)) return@launch
                }
                val subtitle = if (songs.size == 1) {
                    getString(R.string.common_song_subtitle, song.artist, song.name)
                } else {
                    getString(R.string.download_queue_selection_count, songs.size)
                }
                val localDownloadSession = localFile?.let { AccountSessionStore.read(this@BaseDownloadActivity) }
                fun canContinue(): Boolean {
                    if (!isCurrent()) return false
                    if (localDownloadSession == null) return true
                    if (MusicSourceRuntime.isLocalMode() || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return false
                    val current = AccountSessionStore.read(this@BaseDownloadActivity)
                    return current.loggedIn == localDownloadSession.loggedIn && current.user.id == localDownloadSession.user.id
                }
                val selectedChoice = resolveDownloadQualityChoice(
                    songs = songs,
                    subtitle = subtitle,
                    anchorSong = song,
                    localFile = localFile,
                    isCurrent = ::canContinue,
                ) ?: return@launch
                if (!canContinue()) return@launch
                if (localFile != null) {
                    val current = resolveOnlineSong(localFile)
                    if (current == null || current.type != song.type || current.id != song.id || !canContinue()) return@launch
                }
                val summary = downloadQueueCoordinator.enqueue(songs, selectedChoice)
                if (summary.quotaExceeded != null) {
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && !isDestroyed && !isFinishing) {
                        SongDownloadQuotaDialog.show(this@BaseDownloadActivity, summary.quotaExceeded)
                    }
                    onResult(summary)
                    return@launch
                }
                val message = getString(R.string.download_queue_summary, summary.enqueuedKeys.size, summary.skippedKeys.size, summary.failedKeys.size)
                when {
                    summary.failedKeys.isNotEmpty() -> PmMessage.warning(
                        this@BaseDownloadActivity,
                        if (songs.size == 1) getString(R.string.download_queue_enqueue_failed) else message,
                    )
                    songs.size == 1 && summary.enqueuedKeys.isNotEmpty() ->
                        PmMessage.success(this@BaseDownloadActivity, R.string.download_queue_added_single)
                    songs.size == 1 && summary.skippedKeys.isNotEmpty() -> {
                        val key = summary.skippedKeys.first()
                        val text = when (key) {
                            in summary.inaccessibleSkippedKeys -> R.string.download_queue_existing_inaccessible
                            in summary.completedSkippedKeys -> R.string.download_queue_already_completed
                            else -> R.string.download_queue_already_queued
                        }
                        PmMessage.info(this@BaseDownloadActivity, text)
                    }
                    summary.enqueuedKeys.isNotEmpty() -> PmMessage.success(this@BaseDownloadActivity, message)
                    summary.skippedKeys.isNotEmpty() -> PmMessage.info(this@BaseDownloadActivity, message)
                }
                onResult(summary)
            } catch (error: CancellationException) {
                throw error
            } catch (error: retrofit2.HttpException) {
                val message = if (error.code() == 403) R.string.music_source_action_unavailable else R.string.download_queue_enqueue_failed
                PmMessage.error(this@BaseDownloadActivity, message)
            } catch (_: Exception) {
                PmMessage.error(this@BaseDownloadActivity, R.string.download_queue_enqueue_failed)
            } finally {
                downloadFlowActive = false
                onFinished()
            }
        }
    }

    private fun hasDownloadOptionsFor(type: SongType): Boolean =
        MusicSourceRuntime.can(type, MusicCapability.DOWNLOAD) &&
            MusicQualityAccessPolicy.optionsFor(type, readMusicQualityAccessState()).isNotEmpty()

    private suspend fun resolveDownloadQualityChoice(
        songs: List<SongInfo>,
        subtitle: String,
        anchorSong: SongInfo,
        localFile: SongInfo? = null,
        isCurrent: () -> Boolean = { true },
    ): DownloadQualityChoice? {
        if (songs.isEmpty()) return null
        val access = readMusicQualityAccessState()
        val baseOptions = if (SongDownloadQualityRepository.supports(anchorSong.type)) {
            cn.partialy.pm.model.downloadCatalogForDynamicQuery(anchorSong.type)
        } else {
            MusicQualityAccessPolicy.optionsFor(anchorSong.type, access)
        }
        val dynamic = SongDownloadQualityRepository.supports(anchorSong.type)
        val availability = if (dynamic) {
            val loading = PmMessage.loading(this, "正在查询歌曲音质…")
            try {
                coroutineScope {
                    songs.chunked(4).flatMap { chunk ->
                        chunk.map { song -> async { songDownloadQualityRepository.query(song) } }.awaitAll()
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                PmMessage.error(this, "音质查询失败，请重新点击下载重试")
                return null
            } finally {
                loading.dismiss()
            }
        } else emptyList()
        val options = if (!dynamic) baseOptions else baseOptions.mapNotNull { option ->
            val key = option.choice.toPlaybackQualityKey()
            val matches = availability.mapNotNull { it[key] }
            if (matches.isEmpty()) null else {
                val suffix = if (songs.size > 1) "（" + matches.size + "/" + songs.size + " 首）" else {
                    val size = matches.first().get("size")?.takeUnless { it.isJsonNull }?.asLong
                    if (size != null && size > 0) " · " + String.format(java.util.Locale.ROOT, "%.1f MB", size / 1048576.0) else ""
                }
                option.copy(label = option.displayLabel(this) + suffix)
            }
        }
        if (options.isEmpty()) {
            PmMessage.warning(this, "未查询到可下载音质")
            return null
        }
        if (!isCurrent()) return null
        if (localFile != null) {
            val local = localOnlineSongs.localQualities(localFile, anchorSong)
            if (!isCurrent()) return null
            return showDownloadQualityConfirmDialog(
                context = this,
                songSubtitle = subtitle,
                options = options.map { option ->
                    val key = option.choice.toPlaybackQualityKey()
                    when {
                        local.hasQuality(key) -> option.copy(enabled = false, badgeText = getString(R.string.download_quality_on_device))
                        local.hasCompletedRequest(key) -> option.copy(enabled = false, badgeText = getString(R.string.download_quality_existing_request))
                        else -> option
                    }
                },
                song = anchorSong,
                localQualityLabel = local.format,
            )?.choice
        }
        if (anchorSong.type == SongType.KG || anchorSong.type == SongType.WY) {
            when (val resolution = MusicQualityAccessPolicy.resolveDownloadDefaultChoice(
                type = anchorSong.type,
                savedKey = SettingsPrefs.getDownloadQualityKey(this, anchorSong.type),
                access = access,
            )) {
                is DownloadQualityResolution.Allowed -> {
                    val key = resolution.choice.toPlaybackQualityKey()
                    if (!dynamic || availability.all { key in it }) return resolution.choice
                }
                is DownloadQualityResolution.Restricted ->
                    PmMessage.warning(this, R.string.download_default_quality_restricted_fallback)
                DownloadQualityResolution.AskEveryTime -> Unit
            }
        }
        return showDownloadQualityConfirmDialog(
            context = this,
            songSubtitle = subtitle,
            options = options,
            song = anchorSong,
        )?.choice
    }
}
