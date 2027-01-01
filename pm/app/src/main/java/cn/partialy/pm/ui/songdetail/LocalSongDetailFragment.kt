package cn.partialy.pm.ui.songdetail

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.databinding.ContentLocalSongDetailPrimaryBinding
import cn.partialy.pm.databinding.ContentLocalSongDetailSecondaryBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.localmedia.LocalMediaMatchScheduler
import cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
import cn.partialy.pm.localmedia.LocalOnlineSongResolver
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.model.CanonicalSong
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.fromCanonicalSourceOrNull
import cn.partialy.pm.model.toCanonicalSong
import cn.partialy.pm.model.toSongInfo
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.permission.PermissionRegistry
import cn.partialy.pm.permission.PermissionRequestController
import cn.partialy.pm.permission.PermissionStatus
import cn.partialy.pm.permission.PmPermission
import cn.partialy.pm.permission.PmPermissionManager
import cn.partialy.pm.sync.LocalSyncTrackStore
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.imageeditor.PmImageEditorContract
import cn.partialy.pm.ui.imageeditor.PmImageEditorRequest
import cn.partialy.pm.ui.local.LocalMusicLibrarySource
import cn.partialy.pm.ui.local.showLocalSongRemoveConfirmation
import cn.partialy.pm.ui.local.viewModels.LocalMusicViewModel
import cn.partialy.pm.ui.localmedia.LocalMediaMatchOptionsSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmLocalBadgeBinder
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import com.google.gson.Gson
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * 本地歌曲详情：以可信本机快照入场，按真实引用合并当前本机曲库后渲染实时状态。
 * 复用宿主淡蓝白氛围底与范式一磨砂顶栏。
 */
@AndroidEntryPoint
internal class LocalSongDetailFragment : Fragment() {

    @Inject lateinit var librarySource: LocalMusicLibrarySource
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var matchScheduler: LocalMediaMatchScheduler
    @Inject lateinit var matchStore: LocalMediaMatchTaskStore
    @Inject lateinit var localOnlineSongs: LocalOnlineSongResolver
    @Inject lateinit var lyricMatches: LocalLyricMatchRepository
    @Inject lateinit var metadataEditCoordinator: LocalSongMetadataEditCoordinator
    @Inject lateinit var coverSearchService: LocalSongCoverSearchService

    private val model: LocalMusicViewModel by viewModels()
    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        model.onFileDeleteConfirmed(result.resultCode == Activity.RESULT_OK)
    }
    private var pendingWrite: Bundle? = null
    private var pendingImagePick: Bundle? = null
    private val writeConsentLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = pendingWrite ?: return@registerForActivityResult
        pendingWrite = null
        withPendingTrack(pending) { track -> submitPendingWrite(track, pending, result.resultCode == Activity.RESULT_OK) }
    }
    private val cropCoverLauncher = registerForActivityResult(PmImageEditorContract()) { result ->
        val pending = pendingImagePick ?: return@registerForActivityResult
        pendingImagePick = null
        val outputUri = result?.items?.firstOrNull()?.outputUri ?: return@registerForActivityResult
        pending.putString(KEY_IMAGE_URI, outputUri.toString())
        withPendingTrack(pending) { track -> dispatchCoverReplace(track, pending) }
    }
    private val pickLocalImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null || !isAdded || pendingImagePick == null) {
            pendingImagePick = null
            return@registerForActivityResult
        }
        runCatching {
            cropCoverLauncher.launch(
                PmImageEditorRequest(
                    uris = listOf(uri),
                    confirmButtonText = getString(R.string.local_song_detail_cover_crop_confirm),
                    enableDoodle = false,
                    enableMosaic = false,
                ),
            )
        }.onFailure {
            pendingImagePick = null
            PmMessage.warning(this, R.string.local_song_detail_cover_read_failed)
        }
    }
    private val filePermissionController = PermissionRequestController(this) {
        refreshFileAccessEntry()
        startLoad()
    }

    private var primaryBinding: ContentLocalSongDetailPrimaryBinding? = null
    private var secondaryBinding: ContentLocalSongDetailSecondaryBinding? = null
    private var columnsHost: SongDetailColumnsHost? = null
    private var loadJob: Job? = null
    private var generation = 0
    private var canonical: CanonicalSong? = null
    private var currentData: LocalSongDetailData? = null
    private var currentOnline: SongInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingWrite = savedInstanceState?.getBundle(STATE_WRITE)
        pendingImagePick = savedInstanceState?.getBundle(STATE_IMAGE_PICK)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBundle(STATE_WRITE, pendingWrite)
        outState.putBundle(STATE_IMAGE_PICK, pendingImagePick)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val primary = ContentLocalSongDetailPrimaryBinding.inflate(inflater, container, false)
        val secondary = ContentLocalSongDetailSecondaryBinding.inflate(inflater, container, false)
        primaryBinding = primary
        secondaryBinding = secondary
        val host = createSongDetailColumns(
            context = inflater.context,
            primary = primary.root,
            secondary = secondary.root,
            primaryWeight = 0.42f,
            onScrollChanged = { offsetPx -> shareDetailHost()?.onSongDetailScrollChanged(offsetPx) },
        )
        columnsHost = host
        shareDetailHost()?.applyCurrentInsetsTo(host)
        return host.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val primary = primaryBinding ?: return
        val secondary = secondaryBinding ?: return
        applyStaticStyles(primary, secondary)

        val snapshot = arguments?.getString(ARG_CANONICAL)
            ?.let { runCatching { gson.fromJson(it, CanonicalSong::class.java) }.getOrNull() }
        if (snapshot == null || SongType.fromCanonicalSourceOrNull(snapshot.source) != SongType.LOCAL) {
            canonical = null
            renderUnavailable()
            return
        }
        canonical = snapshot
        renderLoading(snapshot)
        bindCommonActions(primary, secondary)
        refreshFileAccessEntry()
        observeMetadataEdits()
    }

    override fun onResume() {
        super.onResume()
        refreshFileAccessEntry()
    }

    private fun observeMetadataEdits() {
        viewLifecycleOwner.lifecycleScope.launch {
            metadataEditCoordinator.editEvents.collect { event ->
                val currentRef = currentData?.track?.reference ?: return@collect
                if (DownloadReadAccess.referenceKey(requireContext(), currentRef) == event.referenceKey) {
                    canonical = canonical?.copy(
                        name = event.title,
                        singer = event.artist,
                        album = event.album,
                    )
                    startLoad()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        startLoad()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        generation++
        primaryBinding = null
        secondaryBinding = null
        columnsHost = null
        currentData = null
        currentOnline = null
        super.onDestroyView()
    }

    internal fun applyContentInsets(topPx: Int, leftPx: Int, rightPx: Int, bottomPx: Int) {
        columnsHost?.applyContentInsets(topPx, leftPx, rightPx, bottomPx)
    }

    private fun startLoad() {
        loadJob?.cancel()
        val snapshot = canonical ?: return
        val appCtx = requireContext().applicationContext
        val gen = ++generation
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    val playbackId = if (LocalSyncTrackStore.isSyncId(snapshot.id)) {
                        LocalSyncTrackStore(appCtx).restore(snapshot.toSongInfo()).id
                    } else snapshot.id
                    val reference = if (playbackId.startsWith("file://")) Uri.parse(playbackId).path.orEmpty() else playbackId
                    if (!isUsableLocalReference(reference)) return@withContext null
                    metadataEditCoordinator.recoverPendingWrite(reference)
                    val key = DownloadReadAccess.referenceKey(appCtx, reference)
                    val tracks = librarySource.queryTracks()
                    val track = tracks.firstOrNull {
                        DownloadReadAccess.referenceKey(appCtx, it.reference) == key
                    } ?: DownloadReadAccess.physicalKey(appCtx, reference)?.let { physicalKey ->
                        tracks.firstOrNull { DownloadReadAccess.physicalKey(appCtx, it.reference) == physicalKey }
                    } ?: return@withContext null
                    val data = loadLocalSongDetail(appCtx, track).copy(matchedLyrics = lyricMatches.get(track.song) != null)
                    val online = if (data.status == LocalDetailStatus.AVAILABLE && !MusicSourceRuntime.isLocalMode()) {
                        localOnlineSongs.resolve(track.song)
                    } else null
                    data to online
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (gen == generation) {
                    renderNotFound()
                    PmMessage.warning(this@LocalSongDetailFragment, R.string.local_music_library_failed)
                }
                return@launch
            }
            if (!isActive || gen != generation) return@launch
            if (result == null) renderNotFound() else render(result.first, result.second)
        }
    }

    private fun bindCommonActions(primary: ContentLocalSongDetailPrimaryBinding, secondary: ContentLocalSongDetailSecondaryBinding) {
        secondary.btnCopyPath.setOnClickListener {
            val path = displayReference(requireContext(), currentData?.track?.reference.orEmpty())
            if (path.isBlank()) return@setOnClickListener
            copyText(path)
        }
        secondary.rowFileName.setOnClickListener {
            val name = currentData?.let { resolveFileName(requireContext(), it.track) }.orEmpty()
            if (name.isBlank()) return@setOnClickListener
            copyText(name)
        }
        secondary.btnAutoMatch.setOnClickListener { openMatchOptions() }
        secondary.btnEditTags.setOnClickListener { requestEditMetadata() }
        secondary.rowFileAccess.setOnClickListener { openFileAccessPermission() }
        secondary.rowChangeCover.setOnClickListener { requestChangeCover() }
        secondary.cardCoverMatch.setOnClickListener { openMatchOptions() }
        secondary.cardLyricMatch.setOnClickListener { openMatchOptions() }
        secondary.cardSourceLink.setOnClickListener {
            val online = currentOnline ?: return@setOnClickListener
            if (MusicSourceRuntime.isLocalMode() || !MusicSourceRuntime.can(online.type, MusicCapability.PLAY)) return@setOnClickListener
            val host = activity ?: return@setOnClickListener
            ShareDetailActivity.startSongDetail(host, online.toCanonicalSong())
        }
        secondary.btnRemove.setOnClickListener {
            val data = currentData ?: return@setOnClickListener
            if (data.status == LocalDetailStatus.LOADING || data.status == LocalDetailStatus.NOT_FOUND) return@setOnClickListener
            showLocalSongRemoveConfirmation(data.track, model, deleteLauncher) { exitDetail() }
        }
    }

    internal fun requestEditMetadata() {
        val data = currentData?.takeIf { it.status == LocalDetailStatus.AVAILABLE } ?: return
        val host = activity ?: return
        if (metadataEditCoordinator.isTrackCurrentlyPlaying(data.track.reference)) {
            PmMinimalDialog.Builder(host)
                .setTitle(getString(R.string.local_song_detail_edit_playing_title))
                .setMessage(getString(R.string.local_song_detail_edit_playing_message))
                .setCancelButton(getString(R.string.cancel))
                .setConfirmButton(getString(R.string.dialog_ok)) {
                    releasePlayingTrack(data.track.reference)
                    openEditSheet(data)
                }
                .show()
            return
        }
        openEditSheet(data)
    }

    private fun releasePlayingTrack(reference: String) {
        val controller = hostActivity()?.musicController ?: return
        val current = controller.currentSong.value ?: return
        val canAdvance = (controller.playNextQueue.value + controller.playList.value).any {
            it.id != current.id || it.type != current.type
        }
        if (canAdvance && metadataEditCoordinator.isTrackCurrentlyPlaying(reference)) {
            controller.next(auto = false)
        }
    }

    private fun openEditSheet(data: LocalSongDetailData) {
        val host = activity ?: return
        val track = data.track
        viewLifecycleOwner.lifecycleScope.launch {
            val capability = withContext(Dispatchers.IO) {
                metadataEditCoordinator.checkWriteCapability(track)
            }
            if (!isAdded || host.isFinishing || host.isDestroyed) return@launch
            val (initialTitle, initialArtist, initialAlbum) = resolveEditableInitialFields(data)
            LocalSongMetadataEditSheet.show(
                activity = host,
                track = track,
                initialTitle = initialTitle,
                initialArtist = initialArtist,
                initialAlbum = initialAlbum,
                capability = capability,
            ) { request ->
                submitEditRequest(request, capability)
            }
        }
    }

    /** 保留曲库中显式清空的字段，只从原文件补齐未知值。 */
    private fun resolveEditableInitialFields(data: LocalSongDetailData): Triple<String, String, String> {
        fun clean(raw: String?): String = raw.orEmpty().trim().takeUnless { it.equals("<unknown>", ignoreCase = true) }.orEmpty()
        fun optional(current: String?, embedded: String?): String = when {
            current == null -> ""
            current.trim().equals("<unknown>", ignoreCase = true) -> clean(embedded)
            else -> clean(current)
        }
        val track = data.track
        val title = clean(track.song.name).ifBlank { clean(data.embedded?.title) }
        val artist = optional(track.song.artist, data.embedded?.artist)
        val album = optional(track.song.album, data.embedded?.album)
        return Triple(title, artist, album)
    }

    private fun submitEditRequest(
        request: LocalSongMetadataEditRequest,
        capability: LocalSongWriteCapability,
    ) {
        val pending = pendingTarget(request.track).apply {
            putString(KEY_TITLE, request.title)
            putString(KEY_ARTIST, request.artist)
            putString(KEY_ALBUM, request.album)
        }
        dispatchWrite(request.track, pending, capability, request.writeToAudioFile)
    }

    private fun requestChangeCover() {
        val data = currentData?.takeIf { it.status == LocalDetailStatus.AVAILABLE } ?: return
        val host = activity ?: return
        if (metadataEditCoordinator.isTrackCurrentlyPlaying(data.track.reference)) {
            PmMinimalDialog.Builder(host)
                .setTitle(getString(R.string.local_song_detail_edit_playing_title))
                .setMessage(getString(R.string.local_song_detail_edit_playing_message))
                .setCancelButton(getString(R.string.cancel))
                .setConfirmButton(getString(R.string.dialog_ok)) {
                    releasePlayingTrack(data.track.reference)
                    openCoverPickerSheet(data)
                }
                .show()
            return
        }
        openCoverPickerSheet(data)
    }

    private fun openCoverPickerSheet(data: LocalSongDetailData) {
        val host = activity ?: return
        val track = data.track
        val (initialTitle, initialArtist, _) = resolveEditableInitialFields(data)
        LocalCoverPickerSheet.show(
            activity = host,
            track = track,
            initialTitle = initialTitle,
            initialArtist = initialArtist,
            searchService = coverSearchService,
            onSelectRemote = { sourceSong, resolution ->
                val pending = pendingTarget(track).apply {
                    putString(KEY_RESOLUTION, resolution.name)
                    putString(KEY_REMOTE_COVER, gson.toJson(sourceSong.toCanonicalSong()))
                }
                dispatchCoverReplace(track, pending)
            },
            onPickLocal = { resolution ->
                pendingImagePick = pendingTarget(track).apply { putString(KEY_RESOLUTION, resolution.name) }
                runCatching { pickLocalImageLauncher.launch("image/*") }.onFailure {
                    pendingImagePick = null
                    PmMessage.warning(this, R.string.local_song_detail_cover_read_failed)
                }
            },
        )
    }

    private fun pendingTarget(track: LocalLibraryTrack) =
        bundleOf(KEY_RECORD_ID to track.recordId, KEY_REFERENCE to track.reference)

    private fun withPendingTrack(pending: Bundle, action: (LocalLibraryTrack) -> Unit) {
        val id = pending.getString(KEY_RECORD_ID) ?: return
        val reference = pending.getString(KEY_REFERENCE) ?: return
        lifecycleScope.launch {
            val track = withContext(Dispatchers.IO) {
                try {
                    librarySource.queryTracksByIds(setOf(id), readFiles = false)[id]?.takeIf { it.reference == reference }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
            if (track == null) {
                val error = if (pending.containsKey(KEY_TITLE)) R.string.local_song_detail_edit_save_failed
                else R.string.local_song_detail_cover_save_failed
                PmMessage.warning(this@LocalSongDetailFragment, error)
            } else action(track)
        }
    }

    private fun dispatchCoverReplace(track: LocalLibraryTrack, pending: Bundle) {
        lifecycleScope.launch {
            val capability = withContext(Dispatchers.IO) {
                metadataEditCoordinator.checkWriteCapability(track, cover = true)
            }
            dispatchWrite(track, pending, capability, writeToAudioFile = true)
        }
    }

    private fun dispatchWrite(
        track: LocalLibraryTrack, pending: Bundle, capability: LocalSongWriteCapability, writeToAudioFile: Boolean,
    ) {
        if (pendingWrite != null) return
        if (writeToAudioFile && capability is LocalSongWriteCapability.NeedsMediaStoreConsent &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        ) {
            val host = activity ?: return
            val launched = runCatching {
                val sender = MediaStore.createWriteRequest(host.contentResolver, listOf(capability.mediaUri)).intentSender
                pendingWrite = pending
                writeConsentLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }.isSuccess
            if (launched) return
            pendingWrite = null
        }
        submitPendingWrite(track, pending, writeToAudioFile && capability == LocalSongWriteCapability.Writable)
    }

    private fun submitPendingWrite(track: LocalLibraryTrack, pending: Bundle, writeToAudioFile: Boolean) {
        pending.getString(KEY_TITLE)?.let { title ->
            metadataEditCoordinator.submit(LocalSongMetadataEditRequest(
                track, title, pending.getString(KEY_ARTIST).orEmpty(), pending.getString(KEY_ALBUM).orEmpty(), writeToAudioFile,
            ))
            return
        }
        val resolution = pending.getString(KEY_RESOLUTION)
            ?.let { name -> CoverResolution.entries.firstOrNull { it.name == name } } ?: CoverResolution.DEFAULT
        pending.getString(KEY_IMAGE_URI)?.let { imageUri ->
            metadataEditCoordinator.submitLocalImageCoverReplace(track, Uri.parse(imageUri), resolution, writeToAudioFile)
            return
        }
        val source = pending.getString(KEY_REMOTE_COVER)?.let { gson.fromJson(it, CanonicalSong::class.java)?.toSongInfo() }
        if (source != null) {
            metadataEditCoordinator.submitRemoteCoverReplace(track, source, resolution, writeToAudioFile)
        }
    }

    private fun openMatchOptions() {
        val data = currentData?.takeIf { it.status == LocalDetailStatus.AVAILABLE } ?: return
        val host = activity ?: return
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) {
            PmMessage.info(this, R.string.local_song_detail_match_unavailable)
            return
        }
        LocalMediaMatchOptionsSheet.open(
            activity = host,
            scheduler = matchScheduler,
            store = matchStore,
            scopeType = "single",
            scopeLabel = getString(R.string.local_song_detail_match_scope),
            tracks = listOf(data.track),
        )
    }

    /** 实时检测并渲染「授权访问文件」权限状态（已授权 / 部分授权 / 未开启）。 */
    private fun refreshFileAccessEntry() {
        val s = secondaryBinding ?: return
        val ctx = context ?: return
        val status = PmPermissionManager.status(ctx, PmPermission.FILES)
        val (labelRes, tintColor) = when (status) {
            PermissionStatus.GRANTED -> R.string.local_song_detail_file_access_granted to
                ContextCompat.getColor(ctx, R.color.personal_cloud_status_done_text)
            PermissionStatus.PARTIALLY_GRANTED -> R.string.local_song_detail_file_access_partial to
                ContextCompat.getColor(ctx, R.color.mine_card_amber_icon_end)
            else -> R.string.local_song_detail_file_access_denied to
                ContextCompat.getColor(ctx, R.color.search_brand)
        }
        s.valFileAccessStatus.setText(labelRes)
        s.valFileAccessStatus.setTextColor(tintColor)
        s.valFileAccessStatus.background = rounded(
            color = ColorUtils.setAlphaComponent(tintColor, 26),
            radiusDp = 999f,
            strokeColor = ColorUtils.setAlphaComponent(tintColor, 76),
            strokeDp = 0.6f,
        )
        s.iconFileAccessArrow.setColorFilter(ContextCompat.getColor(ctx, R.color.search_text_tertiary))
        s.iconChangeCoverArrow.setColorFilter(ContextCompat.getColor(ctx, R.color.search_text_tertiary))
    }

    private fun openFileAccessPermission() {
        val host = activity ?: return
        val status = PmPermissionManager.status(host, PmPermission.FILES)
        if (status.actionable) {
            if (!filePermissionController.request(PmPermission.FILES, allowSettings = true)) {
                PmMessage.warning(this, R.string.local_song_detail_file_access_open_failed)
            }
            return
        }
        val opened = PermissionRegistry.settingsIntents(host, PmPermission.FILES).any { intent ->
            runCatching { startActivity(intent) }.isSuccess
        }
        if (!opened) {
            PmMessage.warning(this, R.string.local_song_detail_file_access_open_failed)
        }
    }

    private fun copyText(value: String) {
        val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("local_song_detail", value))
        PmMessage.success(this, R.string.local_song_detail_copied)
    }

    private fun exitDetail() {
        if (parentFragmentManager.backStackEntryCount > 0) parentFragmentManager.popBackStack()
        else activity?.finish()
    }

    private fun applyStaticStyles(
        primary: ContentLocalSongDetailPrimaryBinding,
        secondary: ContentLocalSongDetailSecondaryBinding,
    ) {
        val ctx = primary.root.context
        val muted = ContextCompat.getColor(ctx, R.color.search_surface_muted)
        val divider = ContextCompat.getColor(ctx, R.color.search_hairline)
        val primaryText = ContextCompat.getColor(ctx, R.color.search_text_primary)

        primary.coverCornerTag.background = rounded(ContextCompat.getColor(ctx, R.color.local_song_detail_cover_scrim), 5f)
        primary.btnPlay.background = brandGradient(ctx, 22f)
        listOf(primary.btnNext, primary.btnLike, primary.btnAddPlaylist).forEach { button ->
            button.background = rounded(muted, 22f, divider, 1f)
            button.setColorFilter(primaryText)
        }
        val iconTintWhite = ContextCompat.getColor(ctx, android.R.color.white)
        secondary.iconCover.background = gradientRounded(
            ContextCompat.getColor(ctx, R.color.mine_card_sky_icon_start),
            ContextCompat.getColor(ctx, R.color.mine_card_sky_icon_end),
            9f,
        )
        secondary.iconLyric.background = gradientRounded(
            ContextCompat.getColor(ctx, R.color.home_card_violet_icon_start),
            ContextCompat.getColor(ctx, R.color.home_card_violet_icon_end),
            9f,
        )
        secondary.iconSource.background = gradientRounded(
            ContextCompat.getColor(ctx, R.color.mine_card_emerald_icon_start),
            ContextCompat.getColor(ctx, R.color.mine_card_emerald_icon_end),
            9f,
        )
        listOf(secondary.iconCover, secondary.iconLyric, secondary.iconSource).forEach { icon ->
            (icon.getChildAt(0) as? ImageView)?.setColorFilter(iconTintWhite)
        }
        secondary.valPath.background = rounded(muted, 10f, divider, 1f)
        secondary.valFolder.background = rounded(muted, 8f)
        secondary.btnRemove.background = gradientRounded(
            ContextCompat.getColor(ctx, R.color.mine_card_rose_icon_start),
            ContextCompat.getColor(ctx, R.color.mine_card_rose_icon_end),
            23f,
        )
    }

    private fun renderLoading(snapshot: CanonicalSong) {
        val p = primaryBinding ?: return
        val s = secondaryBinding ?: return
        p.heroTitle.text = snapshot.name
        p.heroSub.text = listOf(snapshot.singer, snapshot.album).filter(String::isNotBlank).joinToString(" · ")
        p.badgeRow.removeAllViews()
        addBadge(p.badgeRow, sourceBadge(SongType.LOCAL, null), first = true)
        addBadge(p.badgeRow, statusBadge(statusLabel(requireContext(), LocalDetailStatus.LOADING), available = true, loading = true))
        p.missingBanner.isVisible = false
        setPlayEnabled(p, false, LocalDetailStatus.LOADING)
        p.btnNext.isEnabled = false
        p.btnLike.isEnabled = false
        p.btnAddPlaylist.isEnabled = false
        p.specGradeChip.text = getString(R.string.local_song_detail_spec_grade_unknown)
        listOf(p.specCodec, p.specRate, p.specBit, p.specBitrate).forEach {
            it.text = getString(R.string.local_song_detail_unknown)
        }
        p.specChannel.text = getString(R.string.local_song_detail_spec_channel, getString(R.string.local_song_detail_unknown))
        p.specDuration.text = getString(R.string.local_song_detail_spec_duration, formatDuration(requireContext(), snapshot.durationMs))
        s.attachCoverSub.setText(R.string.local_song_detail_cover_none)
        s.attachLyricSub.setText(R.string.local_song_detail_lyric_no)
        s.attachSourceSub.setText(R.string.local_song_detail_source_local)
        listOf(
            s.valFileName, s.valPath, s.valSize, s.valMime, s.valFolder, s.valModified,
            s.tagTitle, s.tagArtist, s.tagAlbum, s.tagYearTrack, s.tagEncoder,
        ).forEach {
            it.text = getString(R.string.local_song_detail_unknown)
        }
        s.rowTagLyrics.isVisible = false
        s.btnEditTags.isVisible = false
        s.btnRemove.isEnabled = false
        shareDetailHost()?.setLocalEditActionVisible(false)
    }

    private fun renderUnavailable() {
        val p = primaryBinding ?: return
        val s = secondaryBinding ?: return
        renderLoading(CanonicalSong("", "local", "", "", ""))
        p.heroTitle.text = getString(R.string.local_song_detail_not_local)
        p.heroSub.text = ""
        p.badgeRow.removeAllViews()
        addBadge(p.badgeRow, statusBadge(statusLabel(requireContext(), LocalDetailStatus.NOT_FOUND), available = false), first = true)
        p.missingBanner.isVisible = true
        p.missingDesc.text = getString(R.string.local_song_detail_not_local)
        setPlayEnabled(p, false, LocalDetailStatus.NOT_FOUND)
        s.btnRemove.isEnabled = false
    }

    private fun renderNotFound() {
        val p = primaryBinding ?: return
        val s = secondaryBinding ?: return
        currentData = null
        currentOnline = null
        p.badgeRow.removeAllViews()
        addBadge(p.badgeRow, statusBadge(getString(R.string.local_song_detail_status_unreadable), available = false), first = true)
        p.missingBanner.isVisible = true
        p.missingDesc.text = getString(R.string.local_song_detail_not_found)
        setPlayEnabled(p, false, LocalDetailStatus.UNREADABLE)
        p.btnNext.isEnabled = false
        p.btnLike.isEnabled = false
        p.btnAddPlaylist.isEnabled = false
        s.btnEditTags.isVisible = false
        shareDetailHost()?.setLocalEditActionVisible(false)
        s.btnRemove.isEnabled = false
    }

    private fun render(data: LocalSongDetailData, online: SongInfo?) {
        val p = primaryBinding ?: return
        val s = secondaryBinding ?: return
        val ctx = requireContext()
        val track = data.track
        val available = data.status == LocalDetailStatus.AVAILABLE
        currentData = data
        currentOnline = online

        p.heroTitle.text = track.song.name
        p.heroSub.text = listOf(track.song.artist, track.song.album.orEmpty())
            .filter(String::isNotBlank).joinToString(" · ")
        renderBadges(p, data)

        val coverBytes = data.coverBytes
        if (coverBytes != null) {
            p.coverImage.load(coverBytes) {
                placeholder(R.drawable.default_music_cover)
                error(R.drawable.default_music_cover)
            }
            p.coverCornerTag.text = getString(
                if (data.coverMatched) R.string.local_song_detail_cover_matched
                else R.string.local_song_detail_cover_embedded,
            )
            p.coverBox.setOnClickListener {
                ImagePreviewDialog.showSingle(ctx, coverBytes, track.song.name)
            }
        } else {
            p.coverImage.load(R.drawable.default_music_cover)
            p.coverCornerTag.setText(R.string.local_song_detail_cover_none)
            p.coverBox.setOnClickListener { if (available) openMatchOptions() }
        }

        p.missingBanner.isVisible = !available
        p.missingDesc.text = getString(R.string.local_song_detail_missing_desc)
        setPlayEnabled(p, available, data.status)
        p.btnNext.isEnabled = available
        p.btnLike.isEnabled = available
        p.btnAddPlaylist.isEnabled = available
        updateLikeButton(p, track.song)
        p.btnNext.setOnClickListener {
            hostActivity()?.musicController?.addPlayNext(track.song)
            PmMessage.success(this, R.string.toast_song_added_to_play_next)
        }
        p.btnLike.setOnClickListener {
            val host = hostActivity() ?: return@setOnClickListener
            val liked = host.loveManager.toggleLikeStatus(track.song)
            updateLikeButton(p, track.song, liked)
            PmMessage.success(this, if (liked) R.string.local_song_detail_like_added else R.string.local_song_detail_like_removed)
        }
        p.btnAddPlaylist.setOnClickListener {
            val host = hostActivity() ?: return@setOnClickListener
            SongMoreMenu.showAddToTargets(host, track.song, host.musicController, playlistCollectionManager)
        }
        p.btnPlay.setOnClickListener {
            if (!available) return@setOnClickListener
            hostActivity()?.musicController?.play(track.song)
        }

        val grade = data.grade
        p.specGradeChip.text = if (grade == null) getString(R.string.local_song_detail_spec_grade_unknown)
        else getString(R.string.local_song_detail_spec_grade, grade.label)
        p.specCodec.text = data.specs.audioCodec.ifBlank { getString(R.string.local_song_detail_unknown) }
        p.specRate.text = formatSampleRate(ctx, data.specs.sampleRateHz)
        p.specBit.text = formatBitDepth(ctx, data.specs.bitDepth)
        p.specBitrate.text = formatBitrate(ctx, data.specs.bitrateKbps)
        p.specChannel.text = getString(
            R.string.local_song_detail_spec_channel,
            formatChannels(ctx, data.specs.channelCount),
        )
        p.specDuration.text = getString(
            R.string.local_song_detail_spec_duration,
            formatDuration(ctx, track.song.durationMs),
        )

        val coverStatusRes = when {
            data.coverMatched -> R.string.local_song_detail_cover_matched
            coverBytes != null -> R.string.local_song_detail_cover_embedded
            available -> R.string.local_song_detail_cover_pending
            else -> R.string.local_song_detail_cover_none
        }
        s.attachCoverSub.setText(coverStatusRes)
        s.valChangeCoverStatus.setText(coverStatusRes)
        s.rowChangeCover.isEnabled = available
        s.rowChangeCover.alpha = if (available) 1f else 0.45f
        s.attachLyricSub.setText(
            when {
                data.matchedLyrics -> R.string.local_song_detail_lyric_matched
                data.hasLyrics -> R.string.local_song_detail_lyric_yes
                else -> R.string.local_song_detail_lyric_no
            },
        )
        val linked = online?.type ?: data.linkedSource
        s.attachSourceSub.text = when {
            MusicSourceRuntime.isLocalMode() -> getString(R.string.local_song_detail_source_offline)
            linked != null -> getString(R.string.local_song_detail_source_linked, SongSourceTagBinder.fullLabel(linked))
            else -> getString(R.string.local_song_detail_source_local)
        }
        s.cardSourceLink.isClickable = online != null && !MusicSourceRuntime.isLocalMode()
        s.cardSourceLink.isFocusable = s.cardSourceLink.isClickable

        s.valFileName.text = resolveFileName(ctx, track).ifBlank { getString(R.string.local_song_detail_unknown) }
        s.valPath.text = displayReference(ctx, track.reference).ifBlank { getString(R.string.local_song_detail_unknown) }
        s.valSize.text = formatFileSize(ctx, data.sizeBytes)
        s.valMime.text = data.mimeLabel.ifBlank { getString(R.string.local_song_detail_unknown) }
        s.valFolder.text = data.folderLabel.ifBlank { getString(R.string.local_song_detail_unknown) }
        s.valModified.text = formatModified(ctx, data.modifiedAt)

        val embedded = data.embedded
        s.tagTitle.text = embedded?.title ?: getString(R.string.local_song_detail_unknown)
        s.tagArtist.text = embedded?.artist ?: getString(R.string.local_song_detail_unknown)
        s.tagAlbum.text = embedded?.album ?: getString(R.string.local_song_detail_unknown)
        s.tagYearTrack.text = listOfNotNull(embedded?.year, embedded?.trackNumber)
            .joinToString(" · ").ifEmpty { getString(R.string.local_song_detail_unknown) }
        s.tagEncoder.text = embedded?.encoder ?: getString(R.string.local_song_detail_unknown)
        s.rowTagLyrics.isVisible = embedded?.hasLyrics == true
        s.tagLyrics.setText(if (embedded?.hasLyrics == true) R.string.local_song_detail_yes else R.string.local_song_detail_no)
        s.btnEditTags.isVisible = available
        shareDetailHost()?.setLocalEditActionVisible(available)
        s.btnRemove.isEnabled = true
    }

    /** 复用 SongSourceTagBinder 与 PmLocalBadgeBinder，保证与本地歌曲列表 100% 一致的 16dp 高度与基线对齐。 */
    private fun renderBadges(p: ContentLocalSongDetailPrimaryBinding, data: LocalSongDetailData) {
        val ctx = requireContext()
        p.badgeRow.removeAllViews()
        var first = true

        addBadge(p.badgeRow, sourceBadge(SongType.LOCAL, currentOnline?.type ?: data.linkedSource), first)
        first = false

        data.grade?.let { grade ->
            val tv = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16f).toInt())
                PmLocalBadgeBinder.bindGrade(this, grade)
            }
            addBadge(p.badgeRow, tv, first)
        }

        if (data.hasLyrics) {
            val tv = TextView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16f).toInt())
                PmLocalBadgeBinder.bindLyric(this, true)
            }
            addBadge(p.badgeRow, tv, first)
        }

        val available = data.status == LocalDetailStatus.AVAILABLE
        addBadge(p.badgeRow, statusBadge(statusLabel(ctx, data.status, data.statusChanged), available = available), first)
    }

    private fun addBadge(row: LinearLayout, view: View, first: Boolean = false) {
        val lp = (view.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16f).toInt())
        lp.gravity = Gravity.CENTER_VERTICAL
        if (!first) lp.marginStart = dp(5f).toInt()
        row.addView(view, lp)
    }

    private fun sourceBadge(type: SongType, linked: SongType?): TextView =
        TextView(requireContext()).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            SongSourceTagBinder.bind(this, type, SongSourceTagBinder.Surface.LIST, linkedLocalSource = linked)
        }

    private fun statusBadge(text: String, available: Boolean, loading: Boolean = false): TextView {
        val ctx = requireContext()
        val fg = when {
            loading -> ContextCompat.getColor(ctx, R.color.search_brand)
            available -> ContextCompat.getColor(ctx, R.color.personal_cloud_status_done_text)
            else -> ContextCompat.getColor(ctx, R.color.pm_dialog_danger)
        }
        return TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(16f).toInt())
            this.text = text
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(dp(5f).toInt(), 0, dp(5f).toInt(), 0)
            background = GradientDrawable().apply {
                cornerRadius = dp(8f)
                setColor(ColorUtils.setAlphaComponent(fg, 26))
                setStroke(1, ColorUtils.setAlphaComponent(fg, 80))
            }
        }
    }

    private fun setPlayEnabled(
        p: ContentLocalSongDetailPrimaryBinding,
        enabled: Boolean,
        status: LocalDetailStatus = LocalDetailStatus.MISSING,
    ) {
        val ctx = requireContext()
        p.btnPlay.isEnabled = enabled
        p.btnPlay.background = if (enabled) brandGradient(ctx, 22f)
        else rounded(ContextCompat.getColor(ctx, R.color.search_surface_muted), 22f)
        val disabledLabel = when (status) {
            LocalDetailStatus.LOADING -> R.string.local_song_detail_play_loading
            LocalDetailStatus.PERMISSION_DENIED -> R.string.local_song_detail_play_permission
            LocalDetailStatus.UNREADABLE, LocalDetailStatus.NOT_FOUND -> R.string.local_song_detail_play_unreadable
            else -> R.string.local_song_detail_play_disabled
        }
        p.btnPlayText.setText(if (enabled) R.string.local_song_detail_play else disabledLabel)
        p.btnPlayText.setTextColor(
            ContextCompat.getColor(ctx, if (enabled) android.R.color.white else R.color.search_text_tertiary),
        )
        p.btnPlayIcon.setColorFilter(
            ContextCompat.getColor(ctx, if (enabled) android.R.color.white else R.color.search_text_tertiary),
        )
        listOf(p.btnNext, p.btnLike, p.btnAddPlaylist).forEach { it.alpha = if (enabled) 1f else 0.45f }
    }

    private fun updateLikeButton(p: ContentLocalSongDetailPrimaryBinding, song: SongInfo, override: Boolean? = null) {
        val host = hostActivity() ?: return
        val liked = override ?: host.loveManager.isSongInLoveList(song)
        p.btnLike.setImageResource(if (liked) R.drawable.ic_love_fill_24 else R.drawable.ic_love_24)
        val ctx = requireContext()
        p.btnLike.setColorFilter(
            ContextCompat.getColor(ctx, if (liked) R.color.pm_dialog_danger else R.color.search_text_primary),
        )
    }

    private fun hostActivity() = activity as? cn.partialy.pm.activity.base.BaseActivity

    private fun shareDetailHost() = activity as? ShareDetailActivity

    private fun brandGradient(ctx: Context, radiusDp: Float): GradientDrawable = gradientRounded(
        ContextCompat.getColor(ctx, R.color.mine_card_sky_icon_start),
        ContextCompat.getColor(ctx, R.color.search_brand),
        radiusDp,
    )

    private fun gradientRounded(startColor: Int, endColor: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(startColor, endColor)).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp)
        }

    private fun rounded(
        color: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeDp: Float = 0f,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp)
        setColor(color)
        if (strokeColor != null && strokeDp > 0f) {
            setStroke(dp(strokeDp).toInt().coerceAtLeast(1), strokeColor)
        }
    }

    private fun dp(value: Float): Float =
        value * resources.displayMetrics.density

    companion object {
        private const val ARG_CANONICAL = "local_song_detail_canonical"
        private const val STATE_WRITE = "local_song_pending_write"
        private const val STATE_IMAGE_PICK = "local_song_pending_image_pick"
        private const val KEY_RECORD_ID = "record_id"
        private const val KEY_REFERENCE = "reference"
        private const val KEY_TITLE = "title"
        private const val KEY_ARTIST = "artist"
        private const val KEY_ALBUM = "album"
        private const val KEY_RESOLUTION = "resolution"
        private const val KEY_IMAGE_URI = "image_uri"
        private const val KEY_REMOTE_COVER = "remote_cover"
        private val gson = Gson()

        /** 仅由非导出详情宿主的可信本机入口调用，禁止从公开分享载荷构造。 */
        internal fun newInstance(song: CanonicalSong): LocalSongDetailFragment = LocalSongDetailFragment().apply {
            arguments = Bundle().apply { putString(ARG_CANONICAL, gson.toJson(song)) }
        }
    }
}
