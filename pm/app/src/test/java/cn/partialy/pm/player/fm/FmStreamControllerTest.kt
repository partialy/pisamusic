package cn.partialy.pm.player.fm

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.fm.FM_REQUEST_FAILED_MESSAGE
import cn.partialy.pm.network.fm.FmFeedDataSource
import cn.partialy.pm.network.fm.FmFeedRepository
import cn.partialy.pm.network.fm.FmFetchSpec
import cn.partialy.pm.network.fm.FmSongPage
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.KgConceptScene
import cn.partialy.pm.network.fm.KgFmCatalog
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.network.fm.QqSimilarBundle
import cn.partialy.pm.network.fm.WyDailyStyleDimension
import cn.partialy.pm.network.fm.WyDailyStyleTag
import cn.partialy.pm.network.fm.WyFmMood
import cn.partialy.pm.network.fm.WyFmScene
import cn.partialy.pm.player.PlaybackContextMode
import cn.partialy.pm.player.history.QueueOriginMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FmStreamControllerTest {

    @Test
    fun `dailyStyle 切换网易每日风格整批替换固定播放队列`() = runBlocking {
        val classical = WyDailyStyleTag(10009, "古典", 1000)
        val sleep = WyDailyStyleTag(50002, "助眠", 5000)
        val source = StubFmDataSource(wyDailyStyleHandler = { tag ->
            FmSongPage(listOf(
                song("${tag.tagId}_1", SongType.WY, "曲目一"),
                song("${tag.tagId}_2", SongType.WY, "曲目二"),
            ), hasMore = false)
        })
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(source, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        assertEquals(FmStartResult.Started, controller.startSession(FmFetchSpec.WyDailyStyle(classical)))
        assertEquals(listOf("10009_1", "10009_2"), gateway.playList.value.map { it.id })
        assertEquals(FmStartResult.Started, controller.startSession(FmFetchSpec.WyDailyStyle(sleep)))
        assertEquals(listOf("50002_1", "50002_2"), gateway.playList.value.map { it.id })
        assertEquals("50002_1", gateway.currentSong.value?.id)
        assertFalse(controller.skipToNextSingle(dislike = false))
    }

    @Test
    fun `SINGLE_FETCH 下一曲自动拉新并支持历史回听`() = runBlocking {
        var seq = 0
        val dataSource = StubFmDataSource(
            wyMoodHandler = {
                seq++
                FmSongPage(listOf(song("wy_$seq", SongType.WY, "Song $seq")))
            },
        )
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        val result = controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertEquals(FmStartResult.Started, result)
        assertEquals("wy_1", gateway.currentSong.value?.id)
        assertTrue(gateway.lastArchivePrevious)

        // 触发下一曲拦截
        assertTrue(gateway.nextInterceptor?.invoke(true) == true)
        assertEquals("wy_2", gateway.currentSong.value?.id)
        assertFalse(gateway.lastArchivePrevious)
        assertTrue(controller.canGoPrevious.value)

        // 触发自然播完拦截
        assertTrue(gateway.streamEndedInterceptor?.invoke() == true)
        assertEquals("wy_3", gateway.currentSong.value?.id)

        // 回听上一首
        assertTrue(controller.previousInStream())
        assertEquals("wy_2", gateway.currentSong.value?.id)
    }

    @Test
    fun `外部切歌后 FM 会话自动失活不误拦播控`() = runBlocking {
        val dataSource = StubFmDataSource(
            wyMoodHandler = { FmSongPage(listOf(song("wy_1", SongType.WY, "Song 1"))) },
        )
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertTrue(controller.activeSession.value != null)

        // 用户从其他页面切播外部歌单
        gateway.playlistSourceId.value = "playlist:12345"
        assertNull(controller.activeSession.value)
        assertFalse(gateway.nextInterceptor?.invoke(true) == true)
        assertFalse(gateway.streamEndedInterceptor?.invoke() == true)
    }

    @Test
    fun `BATCH_REFILL 剩余不超过 2 首时后台静默续拉追加`() = runBlocking {
        var offsetSeen = -1
        val station = KgFmStation("430", 2, "慢摇", "热门", null, null)
        val dataSource = StubFmDataSource(
            kgStationHandler = { _, offset ->
                offsetSeen = offset
                if (offset == 0) {
                    FmSongPage(
                        listOf(
                            song("k1", SongType.KG, "K1"),
                            song("k2", SongType.KG, "K2"),
                            song("k3", SongType.KG, "K3"),
                            song("k4", SongType.KG, "K4"),
                        ),
                        nextOffset = 4,
                        hasMore = true,
                    )
                } else {
                    FmSongPage(listOf(song("k5", SongType.KG, "K5"), song("k6", SongType.KG, "K6")), nextOffset = 6, hasMore = true)
                }
            },
        )
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        controller.startSession(FmFetchSpec.KgStation(station))
        // 初始 4 首，index=0，remaining=3 > 2，不应提前续拉
        assertEquals(4, gateway.playList.value.size)

        // 切到 index=1（remaining=2 <= 2），触发静默续拉
        gateway.currentIndex.value = 1
        assertEquals(4, offsetSeen)
        assertEquals(6, gateway.playList.value.size)
    }

    @Test
    fun `SIMILAR_SNOWBALL 剩余不超过 2 首时以当前曲目为新种子续拉`() = runBlocking {
        val seed1 = song("q_seed_1", SongType.QQ, "Seed 1")
        val seedUsed = mutableListOf<String>()
        val dataSource = StubFmDataSource(
            qqSimilarHandler = { seed ->
                seedUsed += seed.id
                FmSongPage(listOf(song("q_new_${seedUsed.size}", SongType.QQ, "New ${seedUsed.size}")))
            },
        )
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        val initial = listOf(
            song("q1", SongType.QQ, "Q1"),
            song("q2", SongType.QQ, "Q2"),
            song("q3", SongType.QQ, "Q3"),
            song("q4", SongType.QQ, "Q4"),
        )
        controller.startSession(FmFetchSpec.QqSimilar(seed1), initialSongs = initial, startIndex = 0)
        assertEquals(4, gateway.playList.value.size)

        // 切到 index=1（remaining=2 <= 2），以当前曲目 q2 为新种子续拉
        gateway.currentSong.value = initial[1]
        gateway.currentIndex.value = 1

        assertTrue(seedUsed.contains("q2"))
        assertEquals(5, gateway.playList.value.size)
    }

    @Test
    fun `替换队列瞬间或空队列触发 STATE_ENDED 不误判为播完拉新`() = runBlocking {
        var fetchCount = 0
        val dataSource = StubFmDataSource(
            wyMoodHandler = {
                fetchCount++
                FmSongPage(listOf(song("wy_$fetchCount", SongType.WY, "Song $fetchCount")))
            },
        )
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertEquals(1, fetchCount)

        // 模拟 clearMediaItems() 触发的替换态 STATE_ENDED
        gateway.isApplyingPlaylistReplacement = true
        assertFalse(gateway.streamEndedInterceptor?.invoke() == true)
        assertEquals(1, fetchCount)
        gateway.isApplyingPlaylistReplacement = false

        // 模拟空队列 STATE_ENDED
        val savedList = gateway.playList.value
        gateway.playList.value = emptyList()
        assertFalse(gateway.streamEndedInterceptor?.invoke() == true)
        assertEquals(1, fetchCount)
        gateway.playList.value = savedList

        // 正常播完才拉取下一首
        assertTrue(gateway.streamEndedInterceptor?.invoke() == true)
        assertEquals(2, fetchCount)
    }

    @Test
    fun `一起听房间活跃时开启 FM 返回确认态`() = runBlocking {
        val gateway = FakeFmPlaybackGateway().apply { inRoom = true }
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(StubFmDataSource(), Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        val result = controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertEquals(FmStartResult.NeedsExitListenTogether, result)
    }

    @Test
    fun `请求失败时返回登录对应三方账号提示并同步 lastError`() = runBlocking {
        var callCount = 0
        val dataSource = object : FmFeedDataSource by StubFmDataSource() {
            override suspend fun fetchWyMoodSongs(mood: WyFmMood): Result<FmSongPage> {
                callCount++
                return if (callCount == 1) {
                    Result.failure(IllegalStateException(FM_REQUEST_FAILED_MESSAGE))
                } else if (callCount == 2) {
                    Result.success(FmSongPage(listOf(song("wy_ok", SongType.WY, "OK"))))
                } else {
                    Result.failure(IllegalStateException(FM_REQUEST_FAILED_MESSAGE))
                }
            }
        }
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        val failedStart = controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertEquals(FmStartResult.Failed(FM_REQUEST_FAILED_MESSAGE), failedStart)
        assertEquals(FM_REQUEST_FAILED_MESSAGE, controller.lastError.value)

        // 第二次启动成功，切下一首时失败应同步暴露统一错误提示
        val started = controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertEquals(FmStartResult.Started, started)
        assertTrue(controller.skipToNextSingle(dislike = false))
        assertEquals(FM_REQUEST_FAILED_MESSAGE, controller.lastError.value)
    }

    @Test
    fun `FM 启动与切出同步通用播放场景枚举，网易单曲流上一曲无历史重播当前有历史回听`() = runBlocking {
        var seq = 0
        val dataSource = StubFmDataSource(
            wyMoodHandler = {
                seq++
                FmSongPage(listOf(song("wy_$seq", SongType.WY, "Song $seq")))
            },
            kgStationHandler = { _, _ ->
                FmSongPage(listOf(song("kg_1", SongType.KG, "KG 1")))
            },
            qqSimilarHandler = {
                FmSongPage(listOf(song("qq_1", SongType.QQ, "QQ 1")))
            },
        )
        val gateway = FakeFmPlaybackGateway()
        val controller = FmStreamController(
            feedRepository = FmFeedRepository(dataSource, Dispatchers.Unconfined),
            playbackGateway = gateway,
            mainDispatcher = Dispatchers.Unconfined,
        )

        // 网易 FM：标记 FM_WY，无历史点上一曲重播当前曲目
        controller.startSession(FmFetchSpec.WyPersonalMood(WyFmMood.DEFAULT))
        assertEquals(PlaybackContextMode.FM_WY, gateway.currentContextMode)
        assertEquals(0, gateway.replayCurrentCount)
        assertTrue(gateway.previousInterceptor?.invoke(true) == true)
        assertEquals(1, gateway.replayCurrentCount)
        assertEquals("wy_1", gateway.currentSong.value?.id)

        // 切下一首后有历史，点上一曲回听 wy_1 而非重播 wy_2
        assertTrue(gateway.nextInterceptor?.invoke(true) == true)
        assertEquals("wy_2", gateway.currentSong.value?.id)
        assertTrue(gateway.previousInterceptor?.invoke(true) == true)
        assertEquals("wy_1", gateway.currentSong.value?.id)
        assertEquals(1, gateway.replayCurrentCount)

        // 酷狗 FM：标记 FM_KG，不拦截上一曲
        val station = KgFmStation("430", 2, "慢摇", "热门", null, null)
        controller.startSession(FmFetchSpec.KgStation(station))
        assertEquals(PlaybackContextMode.FM_KG, gateway.currentContextMode)
        assertFalse(gateway.previousInterceptor?.invoke(true) == true)

        // QQ FM：标记 FM_QQ，不拦截上一曲
        val seed = song("qq_seed", SongType.QQ, "Seed")
        controller.startSession(FmFetchSpec.QqSimilar(seed))
        assertEquals(PlaybackContextMode.FM_QQ, gateway.currentContextMode)
        assertFalse(gateway.previousInterceptor?.invoke(true) == true)

        // 切回普通歌单后重置为 NORMAL
        gateway.playlistSourceId.value = "playlist:999"
        assertEquals(PlaybackContextMode.NORMAL, gateway.currentContextMode)
    }

    private fun song(id: String, type: SongType, name: String) =
        SongInfo(id = id, type = type, name = name, artist = "Artist", coverUrl = "")

    private class FakeFmPlaybackGateway : FmPlaybackGateway {
        override val currentSong = MutableStateFlow<SongInfo?>(null)
        override val playList = MutableStateFlow<List<SongInfo>>(emptyList())
        override val currentIndex = MutableStateFlow(0)
        override val playlistSourceId = MutableStateFlow<String?>(null)
        override var isApplyingPlaylistReplacement: Boolean = false
        var inRoom = false
        var lastArchivePrevious = false
        var currentContextMode: PlaybackContextMode = PlaybackContextMode.NORMAL
        var replayCurrentCount = 0
        var nextInterceptor: ((Boolean) -> Boolean)? = null
        var previousInterceptor: ((Boolean) -> Boolean)? = null
        var streamEndedInterceptor: (() -> Boolean)? = null

        override fun isInListenTogetherRoom(): Boolean = inRoom
        override suspend fun leaveListenTogetherRoom() {
            inRoom = false
        }
        override fun isPlaylistSource(sourceId: String): Boolean = playlistSourceId.value == sourceId
        override fun replacePlaylist(
            songs: List<SongInfo>,
            startIndex: Int,
            sourceId: String,
            origin: QueueOriginMetadata,
            forceReplace: Boolean,
            archivePrevious: Boolean,
        ) {
            lastArchivePrevious = archivePrevious
            playlistSourceId.value = sourceId
            playList.value = songs
            currentIndex.value = startIndex
            currentSong.value = songs.getOrNull(startIndex)
        }
        override fun appendSongsIfSourceMatches(sourceId: String, songs: List<SongInfo>) {
            if (playlistSourceId.value == sourceId) {
                playList.value = playList.value + songs
            }
        }
        override fun setPlaybackContextMode(mode: PlaybackContextMode) {
            currentContextMode = mode
        }
        override fun setNextRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
            nextInterceptor = interceptor
        }
        override fun setPreviousRequestInterceptor(interceptor: ((manual: Boolean) -> Boolean)?) {
            previousInterceptor = interceptor
        }
        override fun setStreamSongEndedInterceptor(interceptor: (() -> Boolean)?) {
            streamEndedInterceptor = interceptor
        }
        override fun replayCurrentTrack() {
            replayCurrentCount++
        }
    }

    private class StubFmDataSource(
        private val wyMoodHandler: (WyFmMood) -> FmSongPage = { FmSongPage(emptyList()) },
        private val kgStationHandler: (KgFmStation, Int) -> FmSongPage = { _, _ -> FmSongPage(emptyList()) },
        private val qqSimilarHandler: (SongInfo) -> FmSongPage = { FmSongPage(emptyList()) },
        private val wyDailyStyleHandler: (WyDailyStyleTag) -> FmSongPage = { FmSongPage(emptyList()) },
    ) : FmFeedDataSource {
        override fun isLocalMode(): Boolean = false
        override fun canUseSource(source: FmSource): Boolean = true
        override suspend fun fetchKgCatalog(): Result<KgFmCatalog> =
            Result.success(KgFmCatalog(emptyList(), emptyList(), emptyList()))
        override suspend fun fetchKgSceneSongs(scene: KgConceptScene, pageSize: Int): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchKgStationSongs(station: KgFmStation, offset: Int, size: Int): Result<FmSongPage> =
            Result.success(kgStationHandler(station, offset))
        override suspend fun fetchWyMoodSongs(mood: WyFmMood): Result<FmSongPage> =
            Result.success(wyMoodHandler(mood))
        override suspend fun fetchWySceneSongs(scene: WyFmScene): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchWySportBpmSongs(bpm: Int): Result<FmSongPage> =
            Result.success(FmSongPage(emptyList()))
        override suspend fun fetchWyDailyStyleConfigs(): Result<List<WyDailyStyleDimension>> =
            Result.success(emptyList())
        override suspend fun fetchWyDailyStyleSongs(tag: WyDailyStyleTag): Result<FmSongPage> =
            Result.success(wyDailyStyleHandler(tag))
        override suspend fun fetchQqGuessSeeds(): Result<List<SongInfo>> = Result.success(emptyList())
        override suspend fun fetchQqSimilarBundle(seedSong: SongInfo): Result<QqSimilarBundle> {
            val page = qqSimilarHandler(seedSong)
            return Result.success(QqSimilarBundle(seedSong, "相似", emptyList(), page.songs))
        }
    }
}
