package cn.partialy.pm.localmedia

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.lyric.LocalLyricMatchRecord
import cn.partialy.pm.lyric.LocalLyricMatchRepository
import cn.partialy.pm.lyric.LyricFormat
import cn.partialy.pm.lyric.RawLyric
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalMediaMaintenanceTest {
    private val base get() = InstrumentationRegistry.getInstrumentation().context.applicationContext
    private lateinit var root: File
    private lateinit var name: String
    private lateinit var index: LocalMediaIndexDbStore
    private lateinit var files: LocalMediaCoverStore
    private lateinit var tasks: LocalMediaMatchTaskStore
    private lateinit var maintenance: LocalMediaMaintenance
    private lateinit var lyricRepo: LocalLyricMatchRepository
    private lateinit var coverRepo: LocalMediaCoverRepository
    private val source = SongInfo("hash",SongType.KG,"歌","歌手","")

    @Before fun setUp() {
        name="test-media-maintenance-${UUID.randomUUID()}.db"
        root=File(base.cacheDir,"test-media-${UUID.randomUUID()}").apply { mkdirs() }
        val context=object:ContextWrapper(base) {
            override fun getFilesDir():File = root
        }
        index=LocalMediaIndexDbStore(base,name)
        files=LocalMediaCoverStore(context)
        tasks=LocalMediaMatchTaskStore(index)
        lyricRepo=LocalLyricMatchRepository(index)
        coverRepo=LocalMediaCoverRepository(context,index,files)
        maintenance=LocalMediaMaintenance(index,files,tasks,lyricRepo,coverRepo)
    }
    @After fun tearDown() { index.close();base.deleteDatabase(name);root.deleteRecursively() }

    private fun song(id:String)=SongInfo("/test/$id.mp3",SongType.LOCAL,id,"歌手","")
    private fun track(id:String)=LocalLibraryTrack(song(id),song(id).id,emptyList(),"/test","audio/mpeg","$id.mp3",recordId=id)
    private fun lyric(id:String,method:LocalMediaMatchMethod) {
        assertTrue(index.upsertLocalLyricMatch(song(id),LocalLyricMatchRecord("KG","hash","歌","歌手",null,
            RawLyric("[00:01.00]中文",LyricFormat.LRC,"test"),method,fileSignature="sig")))
    }
    private fun file(n:Int):String {
        val path=LocalMediaCoverStore.relativePath(SongType.KG,byteArrayOf(n.toByte()))
        File(root,"local_media/$path").apply { parentFile!!.mkdirs();writeBytes(byteArrayOf(n.toByte())) }
        return path
    }
    private fun cover(id:String,path:String,method:LocalMediaMatchMethod) =
        assertTrue(index.upsertLocalCoverMatch(song(id),source,path,method,"sig"))

    @Test fun autoClearPreservesManualAndSharedFile() = runBlocking {
        lyric("auto",LocalMediaMatchMethod.TAG);lyric("manual",LocalMediaMatchMethod.MANUAL)
        val shared=file(1);val autoOnly=file(2);val orphan=file(3)
        cover("auto",shared,LocalMediaMatchMethod.SEARCH)
        cover("manual",shared,LocalMediaMatchMethod.MANUAL)
        cover("auto2",autoOnly,LocalMediaMatchMethod.TAG)
        val before=maintenance.stats()
        assertEquals(2,before.lyricCount);assertEquals(3,before.coverCount)
        assertEquals(2L,before.coverBytes);assertEquals(1L,before.orphanBytes)
        val result=maintenance.clearAutomatic(true,true)
        assertEquals(1,result.lyrics);assertEquals(2,result.covers)
        assertNull(index.getLocalLyricMatch(song("auto")));assertNotNull(index.getLocalLyricMatch(song("manual")))
        assertNull(index.getCover(song("auto")));assertNotNull(index.getCover(song("manual")))
        assertTrue(File(root,"local_media/$shared").exists())
        assertFalse(File(root,"local_media/$autoOnly").exists());assertFalse(File(root,"local_media/$orphan").exists())
        assertEquals(1L,lyricRepo.version(song("auto")));assertEquals(1L,coverRepo.version(song("auto").id))
        assertEquals(0L,coverRepo.version(song("manual").id))
    }

    @Test fun activeJobBlocksAutomaticClearButNotOrphanCollection() = runBlocking {
        lyric("auto",LocalMediaMatchMethod.SEARCH)
        val orphan=file(4)
        val job=tasks.create("all","全部",LocalMediaMatchOptions(),listOf(track("auto")))
        try { maintenance.clearAutomatic(true,true);fail("active task must block cleanup") }
        catch(_:LocalMediaTaskActiveException) {}
        assertNotNull(index.getLocalLyricMatch(song("auto")))
        assertEquals(1,maintenance.collectOrphans().files)
        assertFalse(File(root,"local_media/$orphan").exists())
        assertNotNull(tasks.pause(job.id))
        try { maintenance.clearAutomatic(true,false);fail("paused task must block cleanup") }
        catch(_:LocalMediaTaskActiveException) {}
        assertNotNull(tasks.cancel(job.id))
        assertEquals(1,maintenance.clearAutomatic(true,false).lyrics)
    }

    @Test fun historyClearPreservesWaitingCandidatesAndActiveJob() = runBlocking {
        val done=tasks.create("all","全部",LocalMediaMatchOptions(),listOf(track("done")))
        assertTrue(tasks.begin(done.id,0))
        val first=requireNotNull(tasks.claim(done.id,0))
        assertTrue(tasks.update(first,lyric=LocalMediaResourceState.SKIPPED,cover=LocalMediaResourceState.SKIPPED,state=LocalMediaItemState.SKIPPED))
        tasks.finishOrWait(done.id,0)
        val waiting=tasks.create("all","全部",LocalMediaMatchOptions(),listOf(track("wait")))
        assertTrue(tasks.begin(waiting.id,0))
        val item=requireNotNull(tasks.claim(waiting.id,0))
        assertTrue(tasks.saveCandidates(item,listOf(LocalMediaCandidate(source,86.0,false,null)),
            LocalMediaResourceState.WAITING_CONFIRMATION,LocalMediaResourceState.SKIPPED))
        tasks.finishOrWait(waiting.id,0)
        val active=tasks.create("all","全部",LocalMediaMatchOptions(),listOf(track("active")))
        assertEquals(1,maintenance.clearHistory().histories)
        assertNull(tasks.getJob(done.id));assertNull(tasks.getItem(done.id,"done"))
        assertNotNull(tasks.getJob(waiting.id));assertEquals(1,tasks.candidates(waiting.id,"wait").size)
        assertEquals(active.id,tasks.activeJob()?.id)
    }
}
