package cn.partialy.pm.utils.localdata

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class LocalMusicDbOpenHelper(context: Context, databaseName: String = DB_NAME) :
    SQLiteOpenHelper(context.applicationContext, databaseName, null, DB_VERSION) {
    private val appContext = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        createLocalPlaylistTables(db)
        createFavoriteTables(db)
        cn.partialy.pm.librarysort.LibrarySortStore.createSchema(db)
        createSyncTables(db)
        createThirdPartyLoginTables(db)
        createCachedPlaybackTables(db)
        createPlaybackAliasTable(db)
        createPlaybackFaultTables(db)
        createPlaybackDiagnosticTables(db)
        createLocalSongTables(db)
        LocalFolderStore.createSchema(db)
        createListeningTables(db)
        AccountLibrarySchema.prepare(db)
        cn.partialy.pm.playlistcover.PlaylistCoverSchema.create(db)
        createAppConfigTable(db)
        cn.partialy.pm.sync.SyncStateSchema.prepare(db, appContext)
        createThirdPartyPlaylistCandidateTables(db)
        createPlaybackSourceMatchCacheTable(db)
        createPlaybackSourceTracesTable(db)
        cn.partialy.pm.utils.artist.FavoriteArtistStore.createSchema(db)
        cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteStore.createSchema(db)
        createDownloadLibraryCacheTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            createFavoriteTables(db)
        }
        if (oldVersion < 3) {
            ensureCanonicalColumns(db)
        }
        if (oldVersion < 4) {
            createSyncTables(db)
        }
        if (oldVersion < 5) {
            ensureSyncOutboxAccountColumn(db)
        }
        if (oldVersion < 6) {
            createThirdPartyLoginTables(db)
        }
        if (oldVersion < 7) {
            createCachedPlaybackTables(db)
        }
        if (oldVersion < 8) {
            createPlaybackFaultTables(db)
        }
        if (oldVersion < 9) {
            createLocalSongTables(db)
        }
        if (oldVersion < 10) {
            ensureCachedPlaybackCatalogColumns(db)
        }
        if (oldVersion < 11) {
            createListeningTables(db)
        }
        if (oldVersion < 12) {
            createPlaybackDiagnosticTables(db)
        }
        if (oldVersion < 13) migratePlaylistSongIdentity(db)
        if (oldVersion < 14) addColumnIfMissing(db, "local_songs", "album", "TEXT NOT NULL DEFAULT ''")
        if (oldVersion < 15) AccountLibrarySchema.prepare(db)
        if (oldVersion < 16) cn.partialy.pm.playlistcover.PlaylistCoverSchema.create(db)
        if (oldVersion < 17) createAppConfigTable(db)
        if (oldVersion < 18) cn.partialy.pm.sync.SyncStateSchema.prepare(db, appContext)
        if (oldVersion < 19) createThirdPartyPlaylistCandidateTables(db)
        if (oldVersion < 20) LocalFolderStore.createSchema(db)
        if (oldVersion < 21) migrateLocalSongBadgesAndDropAudioProfiles(db)
        if (oldVersion < 22) createLocalSongOrderIndex(db)
        if (oldVersion < 23) createPlaybackSourceMatchCacheTable(db)
        if (oldVersion < 24) createPlaybackSourceTracesTable(db)
        if (oldVersion < 25) addColumnIfMissing(db, "cached_playback_records", "expected_total_bytes", "INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 32) addColumnIfMissing(db, "cached_playback_records", "hit_count", "INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 26) {
            addColumnIfMissing(db, "local_songs", "pm_source", "TEXT")
            addColumnIfMissing(db, "local_songs", "pm_source_id", "TEXT")
            addColumnIfMissing(db, "local_songs", "source_tag_state", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "local_songs", "source_tag_checked_at", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, "local_songs", "source_tag_signature", "TEXT")
        }
        if (oldVersion < 27) cn.partialy.pm.utils.artist.FavoriteArtistStore.createSchema(db)
        if (oldVersion < 28) {
            addColumnIfMissing(db, "listening_active_checkpoint", "cover_url", "TEXT")
            addColumnIfMissing(db, "listening_pending_fragments", "cover_url", "TEXT")
        }
        if (oldVersion < 29) createPlaybackAliasTable(db)
        if (oldVersion < 30) cn.partialy.pm.librarysort.LibrarySortStore.createSchema(db)
        if (oldVersion < 31) cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteStore.createSchema(db)
        if (oldVersion < 33) createDownloadLibraryCacheTable(db)
        if (oldVersion < 34) upgradeLocalAudioSpecsV34(db)
        if (oldVersion < 35) addColumnIfMissing(db, "local_songs", "metadata_edited", "INTEGER NOT NULL DEFAULT 0")
    }

    private fun createLocalPlaylistTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_playlists (
                id TEXT PRIMARY KEY,
                source TEXT NOT NULL DEFAULT 'local',
                name TEXT NOT NULL,
                desc TEXT NOT NULL DEFAULT '',
                intro TEXT NOT NULL DEFAULT '',
                cover TEXT NOT NULL DEFAULT '',
                payload_json TEXT NOT NULL DEFAULT '{}',
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_playlist_songs (
                playlist_id TEXT NOT NULL,
                song_id TEXT NOT NULL,
                source TEXT NOT NULL DEFAULT '',
                url_param TEXT NOT NULL DEFAULT '',
                song_type TEXT NOT NULL,
                name TEXT NOT NULL,
                singer TEXT NOT NULL DEFAULT '',
                artist TEXT NOT NULL,
                cover TEXT NOT NULL DEFAULT '',
                cover_url TEXT NOT NULL DEFAULT '',
                album TEXT,
                lyric TEXT,
                duration INTEGER,
                payload_json TEXT NOT NULL DEFAULT '{}',
                sort_order INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (playlist_id, song_type, song_id),
                FOREIGN KEY (playlist_id) REFERENCES local_playlists(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_playlist_songs_order ON local_playlist_songs(playlist_id, sort_order)")
    }

    /** OpenHelper 的升级事务保证换表失败整体回滚。 */
    private fun migratePlaylistSongIdentity(db: SQLiteDatabase) {
        val oldCount = db.rawQuery("SELECT COUNT(*) FROM local_playlist_songs", null).use {
            it.moveToFirst(); it.getLong(0)
        }
        db.execSQL("ALTER TABLE local_playlist_songs RENAME TO local_playlist_songs_v12")
        db.execSQL("DROP INDEX IF EXISTS idx_local_playlist_songs_order")
        createLocalPlaylistTables(db)
        // V3 升级会追加 canonical 列，旧库物理列顺序可能不同，必须显式列名。
        val columns = "playlist_id,song_id,source,url_param,song_type,name,singer,artist,cover,cover_url,album,lyric,duration,payload_json,sort_order,updated_at"
        db.execSQL("INSERT INTO local_playlist_songs ($columns) SELECT $columns FROM local_playlist_songs_v12")
        val newCount = db.rawQuery("SELECT COUNT(*) FROM local_playlist_songs", null).use {
            it.moveToFirst(); it.getLong(0)
        }
        check(oldCount == newCount) { "Playlist migration lost songs" }
        db.execSQL("DROP TABLE local_playlist_songs_v12")
    }

    private fun createFavoriteTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorite_songs (
                source TEXT NOT NULL DEFAULT '',
                url_param TEXT NOT NULL DEFAULT '',
                song_type TEXT NOT NULL,
                song_id TEXT NOT NULL,
                name TEXT NOT NULL,
                singer TEXT NOT NULL DEFAULT '',
                artist TEXT NOT NULL,
                cover TEXT NOT NULL DEFAULT '',
                cover_url TEXT NOT NULL DEFAULT '',
                album TEXT,
                lyric TEXT,
                duration INTEGER,
                payload_json TEXT NOT NULL DEFAULT '{}',
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (song_type, song_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorite_songs_created ON favorite_songs(created_at)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS favorite_playlists (
                source TEXT NOT NULL DEFAULT '',
                playlist_type TEXT NOT NULL,
                playlist_id TEXT NOT NULL,
                name TEXT NOT NULL,
                desc TEXT NOT NULL DEFAULT '',
                intro TEXT NOT NULL DEFAULT '',
                cover TEXT NOT NULL DEFAULT '',
                song_count INTEGER NOT NULL DEFAULT 0,
                payload_json TEXT NOT NULL DEFAULT '{}',
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (playlist_type, playlist_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_favorite_playlists_created ON favorite_playlists(created_at)")
    }

    private fun createSyncTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sync_outbox (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                op_id TEXT NOT NULL UNIQUE,
                item_type TEXT NOT NULL,
                item_key TEXT NOT NULL,
                action TEXT NOT NULL,
                account_id TEXT NOT NULL DEFAULT '',
                payload_json TEXT NOT NULL DEFAULT '{}',
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_outbox_created ON sync_outbox(created_at, id)")
        addColumnIfMissing(db, "sync_outbox", "account_id", "TEXT NOT NULL DEFAULT ''")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sync_outbox_account_created ON sync_outbox(account_id, created_at, id)")
    }

    private fun createThirdPartyLoginTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS third_party_login_sessions (
                source TEXT PRIMARY KEY,
                cookie TEXT NOT NULL DEFAULT '',
                user_id TEXT NOT NULL DEFAULT '',
                username TEXT NOT NULL DEFAULT '',
                nickname TEXT NOT NULL DEFAULT '',
                avatar_url TEXT NOT NULL DEFAULT '',
                background_url TEXT NOT NULL DEFAULT '',
                is_vip INTEGER NOT NULL DEFAULT 0,
                vip_type TEXT NOT NULL DEFAULT '',
                raw_profile_json TEXT NOT NULL DEFAULT '{}',
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun createThirdPartyPlaylistCandidateTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS third_party_playlist_candidates (
                source TEXT NOT NULL,
                playlist_id TEXT NOT NULL,
                name TEXT NOT NULL,
                intro TEXT NOT NULL DEFAULT '',
                cover TEXT NOT NULL DEFAULT '',
                song_count INTEGER NOT NULL DEFAULT 0,
                sort_order INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (source, playlist_id)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_tp_candidates_source_order ON third_party_playlist_candidates(source, sort_order)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS third_party_playlist_cache_meta (
                source TEXT PRIMARY KEY,
                updated_at INTEGER NOT NULL,
                item_count INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    private fun createPlaybackSourceMatchCacheTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playback_source_match_cache (
                cache_key TEXT PRIMARY KEY,
                origin_key TEXT NOT NULL,
                origin_meta_fp TEXT NOT NULL,
                target_source TEXT NOT NULL,
                route_fp TEXT NOT NULL,
                matcher_version INTEGER NOT NULL,
                params_fp TEXT NOT NULL,
                is_negative INTEGER NOT NULL DEFAULT 0,
                candidate_play_ref TEXT,
                candidate_extra_json TEXT,
                candidate_title TEXT,
                candidate_artist TEXT,
                candidate_duration_sec INTEGER,
                match_score REAL,
                actual_quality_key TEXT,
                actual_route_identity TEXT,
                expires_at INTEGER NOT NULL,
                last_accessed_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_psmc_origin ON playback_source_match_cache(origin_key, is_negative, updated_at DESC)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_psmc_lru ON playback_source_match_cache(last_accessed_at ASC)",
        )
    }

    internal fun createPlaybackSourceTracesTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playback_source_traces (
                trace_id TEXT PRIMARY KEY,
                occurred_at INTEGER NOT NULL,
                trigger_reason TEXT NOT NULL DEFAULT 'initial',
                policy_revision INTEGER NOT NULL DEFAULT 0,
                policy_mode TEXT NOT NULL DEFAULT 'prefer',
                entered_fallback INTEGER NOT NULL DEFAULT 0,
                skip_reason TEXT,
                try_order TEXT NOT NULL DEFAULT '',
                origin_source TEXT NOT NULL,
                origin_song_id TEXT NOT NULL,
                origin_title TEXT NOT NULL DEFAULT '',
                origin_artist TEXT NOT NULL DEFAULT '',
                origin_duration_sec INTEGER,
                origin_info_json TEXT NOT NULL DEFAULT '{}',
                kw_info_json TEXT,
                wy_info_json TEXT,
                qq_info_json TEXT,
                kg_info_json TEXT,
                extra_sources_json TEXT,
                final_outcome TEXT NOT NULL,
                actual_source TEXT,
                actual_song_id TEXT,
                actual_quality_key TEXT,
                is_switched INTEGER NOT NULL DEFAULT 0,
                from_match_cache INTEGER NOT NULL DEFAULT 0,
                from_physical_cache INTEGER NOT NULL DEFAULT 0,
                failed_stage TEXT,
                error_summary TEXT,
                total_duration_ms INTEGER NOT NULL DEFAULT 0,
                timeline_json TEXT NOT NULL DEFAULT '[]',
                is_uploaded INTEGER NOT NULL DEFAULT 0,
                uploaded_at INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_pst_occurred_at ON playback_source_traces(occurred_at DESC)",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_pst_upload_occurred ON playback_source_traces(is_uploaded, occurred_at ASC)",
        )
    }

    private fun createCachedPlaybackTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_playback_records (
                song_key TEXT NOT NULL,
                source TEXT NOT NULL,
                source_id TEXT NOT NULL,
                quality_key TEXT NOT NULL,
                name TEXT NOT NULL,
                artist TEXT NOT NULL DEFAULT '',
                album TEXT NOT NULL DEFAULT '',
                cover_url TEXT NOT NULL DEFAULT '',
                duration INTEGER,
                play_url TEXT NOT NULL DEFAULT '',
                cache_key TEXT NOT NULL DEFAULT '',
                cached_bytes INTEGER NOT NULL DEFAULT 0,
                total_bytes INTEGER NOT NULL DEFAULT 0,
                expected_total_bytes INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'partial',
                last_accessed_at INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL,
                payload_json TEXT NOT NULL DEFAULT '{}',
                PRIMARY KEY (song_key, quality_key)
            )
            """.trimIndent()
        )
        addColumnIfMissing(db, "cached_playback_records", "total_bytes", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "cached_playback_records", "expected_total_bytes", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "cached_playback_records", "status", "TEXT NOT NULL DEFAULT 'partial'")
        addColumnIfMissing(db, "cached_playback_records", "last_accessed_at", "INTEGER NOT NULL DEFAULT 0")
        addColumnIfMissing(db, "cached_playback_records", "hit_count", "INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cached_playback_updated ON cached_playback_records(updated_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cached_playback_status_access ON cached_playback_records(status, last_accessed_at DESC)")
    }

    private fun createPlaybackAliasTable(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS playback_cache_aliases (
            origin_cache_key TEXT NOT NULL,
            actual_cache_key TEXT NOT NULL,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY(origin_cache_key, actual_cache_key)
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_playback_alias_actual ON playback_cache_aliases(actual_cache_key)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS trg_playback_cache_alias_delete
            AFTER DELETE ON cached_playback_records BEGIN
            DELETE FROM playback_cache_aliases WHERE actual_cache_key = OLD.cache_key;
            END""")
    }

    private fun createPlaybackFaultTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playback_fault_logs (
                id TEXT PRIMARY KEY,
                scene TEXT NOT NULL,
                failure_type TEXT NOT NULL,
                occurred_at INTEGER NOT NULL,
                method_name TEXT NOT NULL DEFAULT '',
                request_method TEXT NOT NULL DEFAULT '',
                request_url TEXT NOT NULL DEFAULT '',
                request_params_json TEXT NOT NULL DEFAULT '{}',
                nonce_id TEXT NOT NULL DEFAULT '',
                response_code INTEGER,
                response_body TEXT NOT NULL DEFAULT '',
                resolved_url TEXT NOT NULL DEFAULT '',
                error_type TEXT NOT NULL DEFAULT '',
                error_message TEXT NOT NULL DEFAULT '',
                stack_trace TEXT NOT NULL DEFAULT '',
                song_source TEXT NOT NULL DEFAULT '',
                song_id TEXT NOT NULL DEFAULT '',
                quality TEXT NOT NULL DEFAULT '',
                is_upload INTEGER NOT NULL DEFAULT 0,
                uploaded_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_playback_fault_upload_time ON playback_fault_logs(is_upload, occurred_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_playback_fault_occurred ON playback_fault_logs(occurred_at DESC)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playback_fault_state (
                id INTEGER PRIMARY KEY CHECK (id = 1),
                last_reported_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL("INSERT OR IGNORE INTO playback_fault_state(id, last_reported_at) VALUES (1, NULL)")
    }

    private fun createPlaybackDiagnosticTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS playback_diagnostic_events (
                id TEXT PRIMARY KEY,
                session_id TEXT NOT NULL,
                occurred_at INTEGER NOT NULL,
                elapsed_realtime INTEGER NOT NULL,
                event_type TEXT NOT NULL,
                action TEXT NOT NULL DEFAULT '',
                reason TEXT NOT NULL DEFAULT '',
                control_source TEXT NOT NULL DEFAULT '',
                controller_package TEXT NOT NULL DEFAULT '',
                song_source TEXT NOT NULL DEFAULT '',
                song_id TEXT NOT NULL DEFAULT '',
                play_when_ready INTEGER NOT NULL DEFAULT 0,
                is_playing INTEGER NOT NULL DEFAULT 0,
                playback_state INTEGER NOT NULL DEFAULT 0,
                suppression_reason INTEGER NOT NULL DEFAULT 0,
                position_ms INTEGER NOT NULL DEFAULT 0,
                coexistence_mode TEXT NOT NULL DEFAULT '',
                screen_interactive INTEGER NOT NULL DEFAULT 0,
                output_device_types_json TEXT NOT NULL DEFAULT '[]',
                details_json TEXT NOT NULL DEFAULT '{}'
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_playback_diagnostic_time " +
                "ON playback_diagnostic_events(occurred_at DESC, elapsed_realtime DESC, id DESC)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_playback_diagnostic_session " +
                "ON playback_diagnostic_events(session_id, elapsed_realtime, id)"
        )
    }

    private fun createLocalSongTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS local_songs (
                id TEXT PRIMARY KEY,
                origin TEXT NOT NULL,
                media_store_id INTEGER,
                content_uri TEXT NOT NULL DEFAULT '',
                file_path TEXT NOT NULL DEFAULT '',
                title TEXT NOT NULL DEFAULT '',
                artist TEXT NOT NULL DEFAULT '',
                album TEXT NOT NULL DEFAULT '',
                metadata_edited INTEGER NOT NULL DEFAULT 0,
                duration INTEGER,
                size INTEGER,
                mime_type TEXT NOT NULL DEFAULT '',
                display_name TEXT NOT NULL DEFAULT '',
                audio_grade TEXT NOT NULL DEFAULT '',
                has_lyrics INTEGER NOT NULL DEFAULT -1,
                pm_source TEXT,
                pm_source_id TEXT,
                source_tag_state INTEGER NOT NULL DEFAULT 0,
                source_tag_checked_at INTEGER NOT NULL DEFAULT 0,
                source_tag_signature TEXT,
                sample_rate_hz INTEGER NOT NULL DEFAULT 0,
                bit_depth INTEGER NOT NULL DEFAULT 0,
                bitrate_kbps INTEGER NOT NULL DEFAULT 0,
                channel_count INTEGER NOT NULL DEFAULT 0,
                audio_codec TEXT NOT NULL DEFAULT '',
                pm_quality TEXT NOT NULL DEFAULT '',
                file_status INTEGER NOT NULL DEFAULT 0,
                file_status_checked_at INTEGER NOT NULL DEFAULT 0,
                grade_version INTEGER NOT NULL DEFAULT 0,
                is_deleted INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_songs_origin_deleted ON local_songs(origin, is_deleted)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_songs_content_uri ON local_songs(content_uri)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_songs_media_store_id ON local_songs(media_store_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_songs_fallback ON local_songs(display_name, size, duration)")
        createLocalSongOrderIndex(db)
    }

    private fun createLocalSongOrderIndex(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_local_songs_library_order ON local_songs(is_deleted, title COLLATE NOCASE, display_name COLLATE NOCASE)")
    }

    private fun createListeningTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS listening_active_checkpoint (
                account_id TEXT NOT NULL,
                device_id TEXT NOT NULL,
                play_session_id TEXT NOT NULL,
                source TEXT NOT NULL,
                song_id TEXT NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                artist TEXT NOT NULL DEFAULT '',
                album TEXT,
                cover_url TEXT,
                track_duration_ms INTEGER,
                started_at_ms INTEGER NOT NULL,
                last_checkpoint_at_ms INTEGER NOT NULL,
                last_monotonic_ms INTEGER NOT NULL,
                active_elapsed_ms INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (account_id, device_id, play_session_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_listening_checkpoint_account_device ON listening_active_checkpoint(account_id, device_id, last_checkpoint_at_ms DESC)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS listening_pending_fragments (
                event_id TEXT PRIMARY KEY,
                account_id TEXT NOT NULL,
                device_id TEXT NOT NULL,
                play_session_id TEXT NOT NULL,
                source TEXT NOT NULL,
                song_id TEXT NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                artist TEXT NOT NULL DEFAULT '',
                album TEXT,
                cover_url TEXT,
                track_duration_ms INTEGER,
                started_at_ms INTEGER NOT NULL,
                ended_at_ms INTEGER NOT NULL,
                active_duration_ms INTEGER NOT NULL,
                terminal_reason TEXT,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_listening_pending_account_created ON listening_pending_fragments(account_id, created_at_ms)")
    }

    private fun createAppConfigTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS app_config (
                config_key TEXT PRIMARY KEY,
                namespace TEXT NOT NULL DEFAULT 'default',
                schema_version INTEGER NOT NULL DEFAULT 1,
                value_json TEXT NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_app_config_namespace ON app_config(namespace)")
    }

    private fun createDownloadLibraryCacheTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS download_library_cache (
                task_id TEXT PRIMARY KEY NOT NULL,
                reference TEXT NOT NULL,
                file_signature TEXT NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                artist TEXT NOT NULL DEFAULT '',
                album TEXT,
                duration_ms INTEGER,
                mime_type TEXT NOT NULL DEFAULT '',
                display_name TEXT NOT NULL DEFAULT '',
                audio_grade TEXT NOT NULL DEFAULT '',
                has_lyrics INTEGER NOT NULL DEFAULT 0,
                pm_source TEXT,
                pm_source_id TEXT,
                source_tag_state INTEGER NOT NULL DEFAULT 0,
                sample_rate_hz INTEGER NOT NULL DEFAULT 0,
                bit_depth INTEGER NOT NULL DEFAULT 0,
                bitrate_kbps INTEGER NOT NULL DEFAULT 0,
                channel_count INTEGER NOT NULL DEFAULT 0,
                audio_codec TEXT NOT NULL DEFAULT '',
                pm_quality TEXT NOT NULL DEFAULT '',
                file_status INTEGER NOT NULL DEFAULT 0,
                file_status_checked_at INTEGER NOT NULL DEFAULT 0,
                grade_version INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    private fun upgradeLocalAudioSpecsV34(db: SQLiteDatabase) {
        for (table in listOf("local_songs", "download_library_cache")) {
            addColumnIfMissing(db, table, "sample_rate_hz", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, table, "bit_depth", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, table, "bitrate_kbps", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, table, "channel_count", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, table, "audio_codec", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, table, "pm_quality", "TEXT NOT NULL DEFAULT ''")
            addColumnIfMissing(db, table, "file_status", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, table, "file_status_checked_at", "INTEGER NOT NULL DEFAULT 0")
            addColumnIfMissing(db, table, "grade_version", "INTEGER NOT NULL DEFAULT 0")
        }
    }

    companion object {
        @Volatile private var sharedInstance: LocalMusicDbOpenHelper? = null
        fun shared(context: Context): LocalMusicDbOpenHelper = sharedInstance ?: synchronized(this) {
            sharedInstance ?: LocalMusicDbOpenHelper(context.applicationContext).also { sharedInstance = it }
        }
        const val DB_NAME = "pm_local_music.db"
        private const val DB_VERSION = 35
    }

    /** V21：将音频等级与本地歌词标记持久化到 local_songs，迁移旧表数据后删除无用旧表 local_music_audio_profiles。 */
    private fun migrateLocalSongBadgesAndDropAudioProfiles(db: SQLiteDatabase) {
        addColumnIfMissing(db, "local_songs", "audio_grade", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "local_songs", "has_lyrics", "INTEGER NOT NULL DEFAULT -1")
        val hasOldTable = db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'local_music_audio_profiles' LIMIT 1",
            null,
        ).use { it.moveToFirst() }
        if (hasOldTable) {
            runCatching {
                db.execSQL(
                    """
                    UPDATE local_songs
                    SET audio_grade = COALESCE(
                        (SELECT p.grade
                         FROM local_music_audio_profiles p
                         WHERE p.reference = CASE
                             WHEN local_songs.content_uri != '' THEN local_songs.content_uri
                             WHEN local_songs.file_path != '' THEN local_songs.file_path
                             ELSE local_songs.id
                         END
                         LIMIT 1),
                        ''
                    )
                    WHERE audio_grade = ''
                    """.trimIndent()
                )
            }
            db.execSQL("DROP TABLE IF EXISTS local_music_audio_profiles")
        }
    }

    private fun ensureCachedPlaybackCatalogColumns(db: SQLiteDatabase) {
        createCachedPlaybackTables(db)
    }

    private fun ensureSyncOutboxAccountColumn(db: SQLiteDatabase) {
        createSyncTables(db)
    }

    private fun ensureCanonicalColumns(db: SQLiteDatabase) {
        addColumnIfMissing(db, "local_playlists", "source", "TEXT NOT NULL DEFAULT 'local'")
        addColumnIfMissing(db, "local_playlists", "desc", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "local_playlists", "payload_json", "TEXT NOT NULL DEFAULT '{}'")
        addColumnIfMissing(db, "local_playlist_songs", "source", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "local_playlist_songs", "url_param", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "local_playlist_songs", "singer", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "local_playlist_songs", "cover", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "local_playlist_songs", "payload_json", "TEXT NOT NULL DEFAULT '{}'")
        addColumnIfMissing(db, "favorite_songs", "source", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "favorite_songs", "url_param", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "favorite_songs", "singer", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "favorite_songs", "cover", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "favorite_songs", "payload_json", "TEXT NOT NULL DEFAULT '{}'")
        addColumnIfMissing(db, "favorite_playlists", "source", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "favorite_playlists", "desc", "TEXT NOT NULL DEFAULT ''")
        addColumnIfMissing(db, "favorite_playlists", "payload_json", "TEXT NOT NULL DEFAULT '{}'")
        db.execSQL("UPDATE favorite_songs SET source = lower(song_type) WHERE source = ''")
        db.execSQL("UPDATE favorite_songs SET url_param = song_id WHERE url_param = ''")
        db.execSQL("UPDATE favorite_songs SET singer = artist WHERE singer = ''")
        db.execSQL("UPDATE favorite_songs SET cover = cover_url WHERE cover = ''")
        db.execSQL("UPDATE local_playlist_songs SET source = lower(song_type) WHERE source = ''")
        db.execSQL("UPDATE local_playlist_songs SET url_param = song_id WHERE url_param = ''")
        db.execSQL("UPDATE local_playlist_songs SET singer = artist WHERE singer = ''")
        db.execSQL("UPDATE local_playlist_songs SET cover = cover_url WHERE cover = ''")
        db.execSQL("UPDATE favorite_playlists SET source = CASE playlist_type WHEN 'WY' THEN 'wy' WHEN 'IMPORT_WY' THEN 'wy' WHEN 'LOCAL' THEN 'local' ELSE 'kg' END WHERE source = ''")
        db.execSQL("UPDATE favorite_playlists SET desc = intro WHERE desc = ''")
        db.execSQL("UPDATE local_playlists SET desc = intro WHERE desc = ''")
    }

    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, declaration: String) {
        db.rawQuery("PRAGMA table_info($table)", emptyArray()).use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == column) return
            }
        }
        db.execSQL("ALTER TABLE $table ADD COLUMN $column $declaration")
    }
}
