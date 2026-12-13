package cn.partialy.pm.utils.localdata

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PlaybackCacheAliasMigrationTest {
    @Test fun migrationFrom28PreservesCatalogAndClearsAliasesWithRows() {
        val context=ApplicationProvider.getApplicationContext<Context>()
        val name="cache-alias-test-${UUID.randomUUID()}.db"
        try {
            LocalMusicDbOpenHelper(context,name).use { helper ->
                val db=helper.writableDatabase
                db.execSQL("INSERT INTO cached_playback_records(song_key,source,source_id,quality_key,name,cache_key,updated_at) VALUES('KG_a','kg','a','kg:128','song','physical',1)")
                db.execSQL("DROP TRIGGER trg_playback_cache_alias_delete")
                db.execSQL("DROP TABLE playback_cache_aliases")
                db.version=28
            }
            LocalMusicDbOpenHelper(context,name).use { helper ->
                val db=helper.writableDatabase
                assertEquals(29,db.version)
                db.execSQL("INSERT INTO playback_cache_aliases VALUES('requested','physical',1)")
            }
            LocalMusicDbOpenHelper(context,name).use { helper ->
                val db=helper.writableDatabase
                db.rawQuery("SELECT name FROM cached_playback_records WHERE cache_key='physical'",null).use {
                    assertTrue(it.moveToFirst()); assertEquals("song",it.getString(0))
                }
                db.rawQuery("SELECT actual_cache_key FROM playback_cache_aliases WHERE origin_cache_key='requested'",null).use {
                    assertTrue(it.moveToFirst()); assertEquals("physical",it.getString(0))
                }
                db.execSQL("DELETE FROM cached_playback_records WHERE cache_key='physical'")
                db.rawQuery("SELECT count(*) FROM playback_cache_aliases",null).use {
                    assertTrue(it.moveToFirst()); assertEquals(0,it.getInt(0))
                }
            }
        } finally { context.deleteDatabase(name) }
    }
}
