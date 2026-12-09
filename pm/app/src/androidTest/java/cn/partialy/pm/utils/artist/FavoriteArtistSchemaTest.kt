package cn.partialy.pm.utils.artist

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.utils.localdata.LocalMusicDbOpenHelper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FavoriteArtistSchemaTest {
    @Test fun freshInstallAndV26UpgradePreserveOldDataAndAccountScope() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "artist-test-" + UUID.randomUUID() + ".db"
        try {
            LocalMusicDbOpenHelper(context, name).use { helper ->
                val db = helper.writableDatabase
                assertEquals(27, db.version)
                db.execSQL("CREATE TABLE IF NOT EXISTS migration_sentinel (id INTEGER)")
                db.execSQL("INSERT INTO migration_sentinel VALUES (42)")
                db.execSQL("DROP TABLE favorite_artists")
                db.version = 26
            }
            LocalMusicDbOpenHelper(context, name).use { helper ->
                val db = helper.writableDatabase
                assertEquals(27, db.version)
                db.rawQuery("SELECT id FROM migration_sentinel", null).use {
                    assertTrue(it.moveToFirst()); assertEquals(42, it.getInt(0))
                }
                FavoriteArtistStore.createSchema(db)
                for (account in listOf("", "account-a", "account-b")) {
                    db.execSQL("INSERT INTO favorite_artists (account_id,source,artist_id,name,created_at,updated_at) VALUES (?,?,?,?,?,?)",
                        arrayOf<Any>(account, "KG", "3520", "artist", 1L, 1L))
                }
                db.execSQL("DELETE FROM favorite_artists WHERE account_id=? AND source=? AND artist_id=?", arrayOf("account-a", "KG", "3520"))
                db.rawQuery("SELECT account_id FROM favorite_artists ORDER BY account_id", null).use {
                    assertEquals(2, it.count)
                    assertTrue(it.moveToFirst()); assertEquals("", it.getString(0))
                    assertTrue(it.moveToNext()); assertEquals("account-b", it.getString(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
