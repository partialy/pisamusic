package cn.partialy.pm.ui.roam

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.roam.RoamFeedDataSource
import cn.partialy.pm.network.roam.RoamFeedRepository
import cn.partialy.pm.network.roam.RoamSourcePage
import cn.partialy.pm.player.PlaybackClockSnapshot
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.player.source.PlaybackSourceNormalizer
import cn.partialy.pm.player.source.TraditionalToSimplifiedConverter
import cn.partialy.pm.ui.roam.skin.BuiltinTurntableSkins
import cn.partialy.pm.ui.roam.skin.RoamTurntablePrefsRepository
import cn.partialy.pm.ui.roam.skin.TurntableFxPreset
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.localdata.AppConfigRecord
import cn.partialy.pm.utils.localdata.AppConfigStorage
import cn.partialy.pm.utils.localdata.AppConfigStore
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoamViewModelTest {

    private val testNormalizer = PlaybackSourceNormalizer(
        converter = TraditionalToSimplifiedConverter { it },
    )

    @Test
    fun `进入随听加载选碟台但不抢播当前队列`() {
        val gateway = FakeRoamPlaybackGateway()
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 20, maxRounds = 1),
            gateway = gateway,
        )

        vm.ensureInitialBatchLoaded()

        assertEquals(1L, vm.uiState.value.batchId)
        assertEquals(20, vm.uiState.value.deckSongs.size)
        assertNull(vm.uiState.value.errorKind)
        assertTrue(gateway.replacedCalls.isEmpty())
        assertTrue(gateway.playedSongs.isEmpty())
        assertEquals(0, gateway.toggleCount)
    }

    @Test
    fun `外部队列在播时进入随听保持空盘暂停态且切换播放不影响外部`() {
        val externalSong = SongInfo(
            id = "ext_1",
            type = SongType.KG,
            name = "外部歌曲",
            artist = "外部歌手",
            coverUrl = "https://example.com/ext.jpg",
        )
        val gateway = FakeRoamPlaybackGateway().apply {
            activeSourceId = "playlist:999"
            currentSong.value = externalSong
            isPlaying.value = true
        }
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 20, maxRounds = 1),
            gateway = gateway,
        )

        vm.ensureInitialBatchLoaded()

        assertEquals(20, vm.uiState.value.deckSongs.size)
        assertNull(vm.roamActiveSong.value)
        assertFalse(vm.roamIsPlaying.value)

        vm.togglePlayPause()
        assertEquals(0, gateway.toggleCount)
    }

    @Test
    fun `首次丢盘接管外部队列并在同批二次换碟时物理互换槽位且保留 sourceId`() {
        val gateway = FakeRoamPlaybackGateway().apply {
            activeSourceId = "playlist:external"
            isPlaying.value = true
        }
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 60, maxRounds = 1),
            gateway = gateway,
        )
        vm.ensureInitialBatchLoaded()

        val firstSong = vm.uiState.value.deckSongs[5]
        val secondSong = vm.uiState.value.deckSongs[12]

        // 首次丢盘：清空/替换外部队列
        assertTrue(vm.commitDiscPlayback(5, firstSong))
        assertEquals(1, gateway.replacedCalls.size)
        val replace = gateway.replacedCalls.single()
        assertEquals("roam:batch:1", replace.sourceId)
        assertEquals(5, replace.startIndex)
        assertEquals(60, replace.songs.size)
        assertEquals("roam:batch:1", replace.origin.sourceId)
        assertEquals("随听 · 第 1 批", replace.origin.title)
        assertEquals(firstSong, vm.roamActiveSong.value)
        assertTrue(vm.roamIsPlaying.value)

        // 模拟播放器切换到 roam:batch:1 且正在播放 firstSong
        gateway.currentSong.value = firstSong
        gateway.isPlaying.value = true

        // 同批二次换碟：调用 swapAndPlayPreservingSource 并精确互换索引 5 与 12
        assertTrue(vm.commitDiscPlayback(12, secondSong))
        assertEquals(1, gateway.replacedCalls.size)
        assertEquals(listOf(firstSong to secondSong), gateway.swappedCalls)
        assertEquals(secondSong, vm.uiState.value.deckSongs[5])
        assertEquals(firstSong, vm.uiState.value.deckSongs[12])
        assertEquals(secondSong, vm.roamActiveSong.value)

        // 外部切换到其他歌单后，随听自动回到空盘暂停态
        gateway.activeSourceId = "playlist:other"
        assertNull(vm.roamActiveSong.value)
        assertFalse(vm.roamIsPlaying.value)
    }

    @Test
    fun `换一批不打断当前播放且新批上滑后才切换队列来源`() {
        val gateway = FakeRoamPlaybackGateway()
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 30, maxRounds = 1),
            gateway = gateway,
        )
        vm.ensureInitialBatchLoaded()

        val batch1Song = vm.uiState.value.deckSongs.first()
        vm.commitDiscPlayback(0, batch1Song)
        gateway.activeSourceId = "roam:batch:1"
        gateway.currentSong.value = batch1Song

        vm.refreshBatch()

        assertEquals(2L, vm.uiState.value.batchId)
        // 未触发新 replacePlaylist / play / pause
        assertEquals(1, gateway.replacedCalls.size)
        assertEquals(0, gateway.toggleCount)
        assertEquals("roam:batch:1", gateway.activeSourceId)

        val batch2Song = vm.uiState.value.deckSongs[2]
        vm.commitDiscPlayback(2, batch2Song)
        assertEquals(2, gateway.replacedCalls.size)
        assertEquals("roam:batch:2", gateway.replacedCalls.last().sourceId)
    }

    @Test
    fun `刷新始终整批替换为 100 首而不是追加到列表`() {
        val gateway = FakeRoamPlaybackGateway()
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 100, maxRounds = 1),
            gateway = gateway,
        )

        vm.ensureInitialBatchLoaded()
        val batch1Ids = vm.uiState.value.deckSongs.map { it.id }.toSet()
        assertEquals(100, batch1Ids.size)

        vm.refreshBatch()
        val batch2Songs = vm.uiState.value.deckSongs
        assertEquals("刷新后选碟台必须仍为 100 首", 100, batch2Songs.size)
        val batch2Ids = batch2Songs.map { it.id }.toSet()
        assertEquals(100, batch2Ids.size)
        assertTrue("新批次应整批替换为新歌曲", (batch1Ids intersect batch2Ids).isEmpty())
    }

    @Test
    fun `一起听活跃时拦截上滑并在确认退房后先退房再接管队列`() = runBlocking {
        val gateway = FakeRoamPlaybackGateway().apply { inRoom = true }
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 10, maxRounds = 1),
            gateway = gateway,
        )
        val events = mutableListOf<RoamUiEvent>()
        val collectJob = launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }
        try {
            vm.ensureInitialBatchLoaded()
            val target = vm.uiState.value.deckSongs[1]

            assertFalse(vm.commitDiscPlayback(1, target))
            assertTrue(gateway.replacedCalls.isEmpty())
            assertTrue(events.any { it is RoamUiEvent.ConfirmExitListenTogether && it.song == target })

            vm.confirmExitListenTogetherAndPlay(1, target)

            assertEquals(listOf("leave", "replace:roam:batch:1"), gateway.callOrder)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `下拉弃碟拒绝移除在播曲目并在非在播时保留 sourceId`() = runBlocking {
        val gateway = FakeRoamPlaybackGateway()
        val vm = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 10, maxRounds = 1),
            gateway = gateway,
        )
        val events = mutableListOf<RoamUiEvent>()
        val collectJob = launch(Dispatchers.Unconfined) { vm.events.collect { events += it } }
        try {
            vm.ensureInitialBatchLoaded()
            val active = vm.uiState.value.deckSongs[0]
            val other = vm.uiState.value.deckSongs[1]
            gateway.activeSourceId = "roam:batch:1"
            gateway.currentSong.value = active

            assertFalse(vm.dismissDisc(active))
            assertEquals(10, vm.uiState.value.deckSongs.size)
            assertTrue(events.any { it is RoamUiEvent.ActiveSongCannotDismiss })

            assertTrue(vm.dismissDisc(other))
            assertEquals(9, vm.uiState.value.deckSongs.size)
            assertEquals(listOf(other), gateway.removedSongs)
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun `唱机皮肤与氛围模式持久化到 AppConfigStore`() {
        val storage = InMemoryAppConfigStorage()
        val store = AppConfigStore(storage)
        val vm1 = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 5, maxRounds = 1),
            gateway = FakeRoamPlaybackGateway(),
            prefs = RoamTurntablePrefsRepository(store),
        )

        assertEquals(BuiltinTurntableSkins.ID_OBSIDIAN, vm1.uiState.value.activeSkinId)
        assertEquals(TurntableFxPreset.AUTO, vm1.uiState.value.fxMode)

        vm1.selectSkin(BuiltinTurntableSkins.ID_WALNUT_HIFI)
        vm1.selectFxMode(TurntableFxPreset.NEON_RING)

        val vm2 = createViewModel(
            repo = createSingleSourceRepo(countPerRound = 5, maxRounds = 1),
            gateway = FakeRoamPlaybackGateway(),
            prefs = RoamTurntablePrefsRepository(AppConfigStore(storage)),
        )
        assertEquals(BuiltinTurntableSkins.ID_WALNUT_HIFI, vm2.uiState.value.activeSkinId)
        assertEquals(TurntableFxPreset.NEON_RING, vm2.uiState.value.fxMode)

        // 非法皮肤 ID 回退黑曜石
        vm2.selectSkin("unknown_skin")
        assertEquals(BuiltinTurntableSkins.ID_OBSIDIAN, vm2.uiState.value.activeSkinId)
    }

    private fun createViewModel(
        repo: RoamFeedRepository,
        gateway: FakeRoamPlaybackGateway,
        prefs: RoamTurntablePrefsRepository = RoamTurntablePrefsRepository(AppConfigStore(InMemoryAppConfigStorage())),
    ): RoamViewModel = RoamViewModel(
        feedRepository = repo,
        playbackGateway = gateway,
        prefsRepository = prefs,
        failureClassifier = { PmStateKind.ERROR },
        mainDispatcher = Dispatchers.Unconfined,
    )

    private fun createSingleSourceRepo(countPerRound: Int, maxRounds: Int): RoamFeedRepository {
        var seq = 0
        var round = 0
        val fake = object : RoamFeedDataSource {
            override fun isLocalMode(): Boolean = false
            override fun canUseSource(type: SongType): Boolean = type == SongType.KG
            override suspend fun fetchKgTopCard(): Result<RoamSourcePage> {
                round++
                val songs = (0 until countPerRound).map {
                    val id = seq++
                    SongInfo(
                        id = "kg_$id",
                        type = SongType.KG,
                        name = "歌曲_$id",
                        artist = "歌手_$id",
                        coverUrl = "https://example.com/$id.jpg",
                    )
                }
                return Result.success(RoamSourcePage(songs, songs.size, hasMore = round < maxRounds))
            }
            override suspend fun fetchWyStyleSongs(tagId: Int, cursor: Int, size: Int): Result<RoamSourcePage> =
                Result.failure(IllegalStateException("unused"))
            override suspend fun fetchQqRadarRecommend(page: Int): Result<RoamSourcePage> =
                Result.failure(IllegalStateException("unused"))
            override suspend fun loadLocalSongs(): List<SongInfo> = emptyList()
        }
        return RoamFeedRepository(fake, testNormalizer, Dispatchers.Unconfined, Random(0))
    }

    private data class ReplaceCall(
        val songs: List<SongInfo>,
        val startIndex: Int,
        val sourceId: String,
        val origin: QueueOriginMetadata,
    )

    private class FakeRoamPlaybackGateway : RoamPlaybackGateway {
        override val currentSong = MutableStateFlow<SongInfo?>(null)
        override val isPlaying = MutableStateFlow(false)
        override val playbackState = MutableStateFlow(1)
        override val playbackClockSnapshot: StateFlow<PlaybackClockSnapshot> =
            MutableStateFlow(PlaybackClockSnapshot())

        var inRoom = false
        private val _playlistSourceId = MutableStateFlow<String?>(null)
        override val playlistSourceId: StateFlow<String?> get() = _playlistSourceId
        var activeSourceId: String?
            get() = _playlistSourceId.value
            set(value) {
                _playlistSourceId.value = value
            }
        var toggleCount = 0
        val replacedCalls = mutableListOf<ReplaceCall>()
        val playedSongs = mutableListOf<SongInfo>()
        val swappedCalls = mutableListOf<Pair<SongInfo, SongInfo>>()
        val appendedSongs = mutableListOf<Pair<String, List<SongInfo>>>()
        val removedSongs = mutableListOf<SongInfo>()
        val callOrder = mutableListOf<String>()

        override fun isInListenTogetherRoom(): Boolean = inRoom

        override suspend fun leaveListenTogetherRoom() {
            inRoom = false
            callOrder += "leave"
        }

        override fun isPlaylistSource(sourceId: String): Boolean = activeSourceId == sourceId

        override fun replacePlaylist(
            songs: List<SongInfo>,
            startIndex: Int,
            sourceId: String,
            origin: QueueOriginMetadata,
        ) {
            activeSourceId = sourceId
            replacedCalls += ReplaceCall(songs, startIndex, sourceId, origin)
            callOrder += "replace:$sourceId"
        }

        override fun playSong(song: SongInfo) {
            playedSongs += song
            currentSong.value = song
        }

        override fun swapAndPlayPreservingSource(
            currentSong: SongInfo,
            targetSong: SongInfo,
            onResult: (Boolean) -> Unit,
        ): Boolean {
            swappedCalls += currentSong to targetSong
            this.currentSong.value = targetSong
            onResult(true)
            return true
        }

        override fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>) {
            if (activeSourceId == sourceId) {
                appendedSongs += sourceId to songs
            }
        }

        override fun removeSongPreservingSource(song: SongInfo) {
            removedSongs += song
        }

        override fun togglePlayPause() {
            toggleCount++
        }
    }

    private class InMemoryAppConfigStorage : AppConfigStorage {
        private val map = LinkedHashMap<String, AppConfigRecord>()
        override fun get(key: String): AppConfigRecord? = map[key]
        override fun put(record: AppConfigRecord) {
            map[record.key] = record
        }
        override fun delete(key: String) {
            map.remove(key)
        }
        override fun listByNamespace(namespace: String): List<AppConfigRecord> =
            map.values.filter { it.namespace == namespace }.sortedBy { it.key }
    }
}
