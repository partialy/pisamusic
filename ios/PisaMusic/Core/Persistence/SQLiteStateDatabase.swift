import Foundation
import OSLog

/// 用户数据和可清除的媒体缓存使用不同数据库。应用数据通过同一串行执行器访问。
nonisolated final class SQLiteStateDatabase: @unchecked Sendable {
    static let shared = SQLiteStateDatabase(url: URL.applicationSupportDirectory.appending(path: "PisaMusic/state.sqlite"))
    private let url: URL
    private let queue = DispatchQueue(label: "cn.partialy.PisaMusic.database", qos: .utility)
    private var connection: SQLiteConnection?
    private let logger = Logger(subsystem: "cn.partialy.PisaMusic", category: "database")

    init(url: URL) { self.url = url }

    func read<Value>(_ operation: (SQLiteConnection) throws -> Value) throws -> Value {
        try queue.sync { try operation(open()) }
    }

    func write(_ operation: @escaping @Sendable (SQLiteConnection) throws -> Void) {
        queue.async {
            do { try operation(self.open()) }
            catch { self.logger.error("SQLite 写入失败") }
        }
    }

    func perform<Value: Sendable>(_ operation: @escaping @Sendable (SQLiteConnection) throws -> Value) async throws -> Value {
        try await withCheckedThrowingContinuation { continuation in
            queue.async {
                do { continuation.resume(returning: try operation(self.open())) }
                catch { continuation.resume(throwing: error) }
            }
        }
    }

    private func open() throws -> SQLiteConnection {
        if let connection { return connection }
        let database = try SQLiteConnection(url: url)
        let version = try database.query("PRAGMA user_version").first?.first?.integer ?? 0
        guard version <= 4 else { throw SQLiteFailure(code: 1) }
        try database.transaction {
            try database.execute("""
                CREATE TABLE IF NOT EXISTS playback_queues (
                    scope TEXT NOT NULL, kind INTEGER NOT NULL, id TEXT NOT NULL, sort_index INTEGER NOT NULL,
                    title TEXT NOT NULL, current_index INTEGER NOT NULL, position REAL NOT NULL, play_mode TEXT NOT NULL,
                    created_at REAL NOT NULL, updated_at REAL NOT NULL, PRIMARY KEY(scope,kind,id)
                )
                """)
            try database.execute("""
                CREATE TABLE IF NOT EXISTS playback_queue_items (
                    scope TEXT NOT NULL, kind INTEGER NOT NULL, queue_id TEXT NOT NULL, sort_index INTEGER NOT NULL,
                    song_key TEXT NOT NULL, song_json BLOB NOT NULL, PRIMARY KEY(scope,kind,queue_id,sort_index),
                    FOREIGN KEY(scope,kind,queue_id) REFERENCES playback_queues(scope,kind,id) ON DELETE CASCADE
                )
                """)
            try database.execute("CREATE INDEX IF NOT EXISTS playback_queue_order ON playback_queues(scope,kind,sort_index)")
            try database.execute("CREATE UNIQUE INDEX IF NOT EXISTS playback_current_per_scope ON playback_queues(scope) WHERE kind=0")
            try database.execute("""
                CREATE TABLE IF NOT EXISTS local_music (
                    path TEXT PRIMARY KEY, sort_index INTEGER NOT NULL, id TEXT NOT NULL, format TEXT NOT NULL,
                    size INTEGER NOT NULL, bitrate INTEGER, sample_rate INTEGER, bit_depth INTEGER, has_lyrics INTEGER NOT NULL,
                    title TEXT NOT NULL, artist TEXT NOT NULL, album TEXT NOT NULL, duration REAL NOT NULL,
                    modified REAL NOT NULL, artwork_id TEXT
                )
                """)
            try database.execute("CREATE TABLE IF NOT EXISTS local_music_excluded (path TEXT PRIMARY KEY)")
            try database.execute("""
                CREATE TABLE IF NOT EXISTS local_playlists (
                    id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, created_at REAL NOT NULL
                )
                """)
            try database.execute("""
                CREATE TABLE IF NOT EXISTS local_playlist_items (
                    playlist_id TEXT NOT NULL REFERENCES local_playlists(id) ON DELETE CASCADE,
                    track_key TEXT NOT NULL, sort_index INTEGER NOT NULL, song_json BLOB NOT NULL,
                    PRIMARY KEY(playlist_id,track_key)
                )
                """)
            try database.execute("CREATE INDEX IF NOT EXISTS local_playlist_order ON local_playlist_items(playlist_id,sort_index)")
            try database.execute("""
                CREATE TABLE IF NOT EXISTS download_tasks (
                    id TEXT PRIMARY KEY NOT NULL,
                    environment TEXT NOT NULL,
                    source TEXT NOT NULL,
                    song_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    album TEXT NOT NULL,
                    cover_url TEXT,
                    duration REAL NOT NULL,
                    quality_key TEXT NOT NULL,
                    quality_label TEXT,
                    extra_json BLOB,
                    status TEXT NOT NULL,
                    progress REAL NOT NULL,
                    downloaded_bytes INTEGER NOT NULL,
                    total_bytes INTEGER NOT NULL,
                    error_message TEXT,
                    pause_reason TEXT,
                    batch_id TEXT,
                    protocol_version INTEGER NOT NULL,
                    actual_source TEXT,
                    actual_song_id TEXT,
                    actual_quality_key TEXT,
                    resource_identity TEXT,
                    downgraded INTEGER NOT NULL,
                    resume_etag TEXT,
                    resume_last_modified TEXT,
                    resume_total_bytes INTEGER,
                    staging_file TEXT,
                    relative_path TEXT,
                    lyric_relative_path TEXT,
                    file_size INTEGER,
                    created_at REAL NOT NULL,
                    updated_at REAL NOT NULL,
                    completed_at REAL
                )
                """)
            try database.execute("CREATE INDEX IF NOT EXISTS idx_download_tasks_env_status ON download_tasks(environment,status,updated_at)")
            try database.execute("CREATE INDEX IF NOT EXISTS idx_download_tasks_identity ON download_tasks(environment,source,song_id)")
            try database.execute("""
                CREATE TABLE IF NOT EXISTS local_music_links (
                    relative_path TEXT PRIMARY KEY NOT NULL,
                    source TEXT NOT NULL,
                    song_id TEXT NOT NULL,
                    quality_key TEXT,
                    quality_label TEXT,
                    task_id TEXT,
                    updated_at REAL NOT NULL
                )
                """)
            try database.execute("CREATE INDEX IF NOT EXISTS idx_local_music_links_identity ON local_music_links(source,song_id)")
            if version < 4 {
                try database.execute("ALTER TABLE download_tasks ADD COLUMN batch_owner TEXT")
            }
            try database.execute("PRAGMA user_version=4")
        }
        connection = database
        return database
    }
}
