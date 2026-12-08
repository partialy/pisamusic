package cn.partialy.pm.localmedia

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.database.sqlite.SQLiteDatabase
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.utils.LocalMediaIndexDbStore
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalMediaMigrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().context.applicationContext
    private fun fixture(version:Int, setup:(SQLiteDatabase)->Unit, verify:(String)->Unit) {
        val name="test-media-migration-${UUID.randomUUID()}.db"
        try {
            context.openOrCreateDatabase(name,0,null).use { d -> setup(d);d.version=version }
            verify(name)
        } finally { context.deleteDatabase(name) }
    }

    @Test fun v25MainLibraryPreservesExistingRowAndDefaultsToUnknown() {
        fixture(25,{ d ->
            d.execSQL("CREATE TABLE local_songs(id TEXT PRIMARY KEY,title TEXT NOT NULL,content_uri TEXT,has_lyrics INTEGER)")
            d.execSQL("INSERT INTO local_songs VALUES('old','历史歌曲','content://test/1',1)")
        }) { name ->
            LocalMusicDbOpenHelper(context,name).use { helper ->
                val db=helper.writableDatabase
                assertEquals(26,db.version)
                db.rawQuery("SELECT id,title,has_lyrics,pm_source,pm_source_id,source_tag_state,source_tag_checked_at,source_tag_signature FROM local_songs",null).use { c ->
                    assertTrue(c.moveToFirst());assertEquals("old",c.getString(0))
                    assertEquals("历史歌曲",c.getString(1));assertEquals(1,c.getInt(2))
                    assertTrue(c.isNull(3));assertTrue(c.isNull(4));assertEquals(0,c.getInt(5))
                    assertEquals(0L,c.getLong(6));assertTrue(c.isNull(7))
                }
            }
        }
    }

    @Test fun v3MediaIndexKeepsManualLyricAndLegacyCover() {
        fixture(3,{ d ->
            d.execSQL("CREATE TABLE local_lyric_match(song_key TEXT PRIMARY KEY NOT NULL,source_type TEXT NOT NULL,source_song_id TEXT NOT NULL,source_song_name TEXT NOT NULL,source_artist TEXT NOT NULL,format TEXT NOT NULL,lyric TEXT NOT NULL,translated_text TEXT,roman_text TEXT,source_duration_ms INTEGER,updated_at INTEGER NOT NULL)")
            d.execSQL("INSERT INTO local_lyric_match VALUES('LOCAL:/test.mp3','KG','hash','歌','歌手','LRC','[00:01.00]原词',NULL,NULL,1000,1)")
            d.execSQL("CREATE TABLE cover_index(song_key TEXT PRIMARY KEY,song_type TEXT NOT NULL,song_id TEXT NOT NULL,song_name TEXT NOT NULL,artist TEXT NOT NULL,cover_source TEXT NOT NULL,cover_value TEXT NOT NULL,updated_at INTEGER NOT NULL)")
            d.execSQL("INSERT INTO cover_index VALUES('LOCAL:/test.mp3','LOCAL','/test.mp3','歌','歌手','embedded','legacy',1)")
        }) { name ->
            val index=LocalMediaIndexDbStore(context,name)
            try {
                assertEquals(4,index.matchDatabase.version)
                val song=SongInfo("/test.mp3",SongType.LOCAL,"歌","歌手","")
                val match=requireNotNull(index.getLocalLyricMatch(song))
                assertEquals(LocalMediaMatchMethod.MANUAL,match.method)
                assertEquals("[00:01.00]原词",match.raw.text);assertNull(match.fileSignature)
                val cover=requireNotNull(index.getCover(song))
                assertEquals("legacy",cover.value);assertNull(cover.method);assertEquals(0L,cover.revision)
                assertNull(LocalMediaMatchTaskStore(index).activeJob())
            } finally { index.close() }
        }
    }
}
