package cn.partialy.pm.localmedia

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalMediaMatchTaskStoreTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().context.applicationContext
    private lateinit var name: String
    private lateinit var index: LocalMediaIndexDbStore
    private lateinit var store: LocalMediaMatchTaskStore
    @Before fun setUp() {
        name = "test-local-media-${UUID.randomUUID()}.db"
        index = LocalMediaIndexDbStore(context, name)
        store = LocalMediaMatchTaskStore(index)
    }
    @After fun tearDown() { index.close(); context.deleteDatabase(name) }
    private fun track(id: String): LocalLibraryTrack {
        val song = SongInfo("/test/$id.mp3",SongType.LOCAL,"歌$id","歌手","",durationMs=180000)
        return LocalLibraryTrack(song,song.id,emptyList(),"/test","audio/mpeg","$id.mp3",recordId=id)
    }
    private fun job(vararg ids: String) = store.create("all","全部",LocalMediaMatchOptions(),ids.map(::track))
    private fun source() = SongInfo("hash",SongType.KG,"歌曲","歌手","https://example.com/cover.jpg",durationMs=180000)

    @Test fun pauseInvalidatesGenerationAndKeepsCheckpoint() {
        val job = job("1","2")
        assertTrue(store.begin(job.id,job.generation))
        val first = requireNotNull(store.claim(job.id,job.generation))
        assertTrue(store.update(first,signature="sig",lyric=LocalMediaResourceState.SUCCESS))
        assertNotNull(store.pause(job.id))
        assertFalse(store.canCommit(first))
        assertFalse(store.update(first,state=LocalMediaItemState.SUCCESS))
        val resumed = requireNotNull(store.resume(job.id))
        assertTrue(store.begin(resumed.id,resumed.generation))
        val reclaimed = requireNotNull(store.claim(resumed.id,resumed.generation))
        assertEquals(first.recordId,reclaimed.recordId)
        assertEquals("sig",reclaimed.signature)
        assertEquals(LocalMediaResourceState.SUCCESS,reclaimed.lyric)
        assertNotEquals(first.generation,reclaimed.generation)
    }

    @Test fun candidateSurvivesReopenAndConfirmationRequeuesOnlyMissingResource() {
        val job=job("1")
        assertTrue(store.begin(job.id,job.generation))
        val first=requireNotNull(store.claim(job.id,job.generation))
        assertTrue(store.update(first,signature="sig",lyric=LocalMediaResourceState.SUCCESS))
        val candidate=LocalMediaCandidate(source(),86.0,false,null)
        assertTrue(store.saveCandidates(first,listOf(candidate),LocalMediaResourceState.SUCCESS,
            LocalMediaResourceState.WAITING_CONFIRMATION))
        assertEquals(LocalMediaDrainResult.DONE,store.finishOrWait(job.id,job.generation))
        assertEquals(LocalMediaJobState.PARTIAL_COMPLETED,store.getJob(job.id)?.state)
        index.close()
        index=LocalMediaIndexDbStore(context,name)
        store=LocalMediaMatchTaskStore(index)
        assertEquals("hash",store.candidates(job.id,"1").single().song.id)
        val confirmed=requireNotNull(store.confirm(job.id,"1","KG","hash"))
        assertTrue(store.begin(job.id,confirmed.generation))
        val next=requireNotNull(store.claim(job.id,confirmed.generation))
        assertEquals(LocalMediaResourceState.SUCCESS,next.lyric)
        assertEquals("hash",store.chosenCandidate(next)?.id)
        assertTrue(store.update(next,cover=LocalMediaResourceState.SUCCESS,state=LocalMediaItemState.SUCCESS))
        assertEquals(LocalMediaDrainResult.DONE,store.finishOrWait(job.id,confirmed.generation))
        assertEquals(LocalMediaJobState.COMPLETED,store.getJob(job.id)?.state)
    }

    @Test fun cooldownBlocksFurtherClaimsAndCancelRejectsLateUpdates() {
        val job=job("1","2")
        assertTrue(store.begin(job.id,0))
        val first=requireNotNull(store.claim(job.id,0))
        assertTrue(store.update(first,state=LocalMediaItemState.PENDING,attempt=1,
            retryAt=System.currentTimeMillis()+60_000))
        assertNull(store.claim(job.id,0))
        assertEquals(LocalMediaDrainResult.RETRY,store.finishOrWait(job.id,0))
        assertEquals(LocalMediaJobState.WAITING_NETWORK,store.getJob(job.id)?.state)
        assertNotNull(store.cancel(job.id))
        assertFalse(store.canCommit(first))
        assertEquals(2,store.progress(job.id)?.counts?.get(LocalMediaItemState.CANCELLED))
    }

    @Test fun interruptedWorkerReclaimsOnlyUnfinishedItems() {
        val job=job("1","2")
        assertTrue(store.begin(job.id,0))
        val first=requireNotNull(store.claim(job.id,0))
        assertTrue(store.update(first,lyric=LocalMediaResourceState.SUCCESS,cover=LocalMediaResourceState.SKIPPED,
            state=LocalMediaItemState.SUCCESS))
        val second=requireNotNull(store.claim(job.id,0))
        store.releaseInterrupted(job.id,0)
        assertTrue(store.begin(job.id,0))
        assertEquals(second.recordId,store.claim(job.id,0)?.recordId)
        assertEquals(1,store.progress(job.id)?.counts?.get(LocalMediaItemState.SUCCESS))
    }

    @Test fun activeJobExcludesDuplicateStart() {
        val job=job("1")
        try { job("2"); fail("expected existing task protection") } catch (_: IllegalStateException) {}
        assertEquals(job.id,store.activeJob()?.id)
    }

    @Test fun resourceAndCheckpointCommitTogetherOrRollbackTogether() {
        val job = job("1")
        assertTrue(store.begin(job.id, 0))
        val item = requireNotNull(store.claim(job.id, 0))
        val target = track("1").song
        val remote = source()
        val raw = cn.partialy.pm.lyric.RawLyric("[00:01.00]hello",cn.partialy.pm.lyric.LyricFormat.LRC,"test")
        val record = cn.partialy.pm.lyric.LocalLyricMatchRecord(remote.type.name,remote.id,remote.name,
            remote.artist,remote.durationMs,raw,LocalMediaMatchMethod.TAG,fileSignature="sig")
        try {
            index.upsertLocalLyricMatch(target,record,canCommit={store.canCommit(item)},onSaved={
                store.markResourceSaved(item,true)
                error("rollback test")
            })
            fail("expected transaction rollback")
        } catch (_: IllegalStateException) {}
        assertNull(index.getLocalLyricMatch(target))
        assertEquals(LocalMediaResourceState.PENDING,store.getItem(job.id,"1")?.lyric)
        assertTrue(index.upsertLocalLyricMatch(target,record,canCommit={store.canCommit(item)},onSaved={
            store.markResourceSaved(item,true)
        }))
        assertNotNull(index.getLocalLyricMatch(target))
        assertEquals(LocalMediaResourceState.SUCCESS,store.getItem(job.id,"1")?.lyric)
    }
}
