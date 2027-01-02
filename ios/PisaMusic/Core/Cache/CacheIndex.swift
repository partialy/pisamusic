import Foundation

/// SQLite 触发器维护分类字节总量，8GB 级分片缓存写入时无需反复 SUM 全表。
nonisolated final class CacheIndex {
    struct Row {
        let key: String
        let size: Int64
        let expires: Double
    }

    private let db: SQLiteConnection

    init(url: URL) throws {
        db = try SQLiteConnection(url: url)
        try db.transaction {
            try db.execute("CREATE TABLE IF NOT EXISTS entries (kind TEXT NOT NULL, key TEXT NOT NULL, size INTEGER NOT NULL, expires REAL NOT NULL, accessed REAL NOT NULL, PRIMARY KEY(kind,key))")
            try db.execute("CREATE INDEX IF NOT EXISTS entries_lru ON entries(kind,accessed)")
            try db.execute("CREATE INDEX IF NOT EXISTS entries_expiry ON entries(kind,expires)")
            try db.execute("CREATE TABLE IF NOT EXISTS cache_totals(kind TEXT PRIMARY KEY, size INTEGER NOT NULL)")
            // 兼容已有缓存索引，以实际记录重建统计，不移动媒体文件。
            try db.execute("DELETE FROM cache_totals")
            try db.execute("INSERT INTO cache_totals(kind,size) SELECT kind,SUM(size) FROM entries GROUP BY kind")
            try db.execute("""
                CREATE TRIGGER IF NOT EXISTS cache_insert AFTER INSERT ON entries BEGIN
                INSERT INTO cache_totals(kind,size) VALUES(NEW.kind,NEW.size)
                ON CONFLICT(kind) DO UPDATE SET size=size+NEW.size; END
                """)
            try db.execute("""
                CREATE TRIGGER IF NOT EXISTS cache_delete AFTER DELETE ON entries BEGIN
                UPDATE cache_totals SET size=size-OLD.size WHERE kind=OLD.kind; END
                """)
            try db.execute("""
                CREATE TRIGGER IF NOT EXISTS cache_update AFTER UPDATE OF size ON entries BEGIN
                UPDATE cache_totals SET size=size+NEW.size-OLD.size WHERE kind=NEW.kind; END
                """)
        }
    }

    func entry(_ key: MediaCacheKey) throws -> Row? {
        try rows("SELECT key,size,expires FROM entries WHERE kind=? AND key=?", [.text(key.kind.rawValue), .text(key.digest)]).first
    }

    func touch(_ key: MediaCacheKey) throws {
        try db.execute("UPDATE entries SET accessed=? WHERE kind=? AND key=?",
                       [.real(Date().timeIntervalSince1970), .text(key.kind.rawValue), .text(key.digest)])
    }

    func put(_ key: MediaCacheKey, size: Int64, expires: Double) throws {
        try db.execute("""
            INSERT INTO entries(kind,key,size,expires,accessed) VALUES(?,?,?,?,?)
            ON CONFLICT(kind,key) DO UPDATE SET size=excluded.size,expires=excluded.expires,accessed=excluded.accessed
            """, [.text(key.kind.rawValue), .text(key.digest), .integer(size), .real(expires), .real(Date().timeIntervalSince1970)])
    }

    func total(_ kind: MediaCacheKind) throws -> Int64 {
        try db.query("SELECT size FROM cache_totals WHERE kind=?", [.text(kind.rawValue)]).first?.first?.integer ?? 0
    }

    func expired(_ kind: MediaCacheKind) throws -> [Row] {
        try rows("SELECT key,size,expires FROM entries WHERE kind=? AND expires<=?", [.text(kind.rawValue), .real(Date().timeIntervalSince1970)])
    }

    func oldest(_ kind: MediaCacheKind) throws -> [Row] {
        try rows("SELECT key,size,expires FROM entries WHERE kind=? ORDER BY accessed LIMIT 128", [.text(kind.rawValue)])
    }

    func all(_ kind: MediaCacheKind) throws -> [Row] {
        try rows("SELECT key,size,expires FROM entries WHERE kind=?", [.text(kind.rawValue)])
    }

    func remove(_ key: MediaCacheKey) throws {
        try db.execute("DELETE FROM entries WHERE kind=? AND key=?", [.text(key.kind.rawValue), .text(key.digest)])
    }

    func remove(_ kind: MediaCacheKind, keys: [String]) throws {
        guard !keys.isEmpty else { return }
        try db.transaction {
            try db.executeMany("DELETE FROM entries WHERE kind=? AND key=?", keys.map { [.text(kind.rawValue), .text($0)] })
        }
    }

    func clear(_ kind: MediaCacheKind) throws {
        try db.execute("DELETE FROM entries WHERE kind=?", [.text(kind.rawValue)])
    }

    private func rows(_ sql: String, _ values: [SQLiteValue]) throws -> [Row] {
        try db.query(sql, values).compactMap { row in
            guard let digest = row[0].text, digest.utf8.count == 64,
                  digest.utf8.allSatisfy({ (48...57).contains($0) || (97...102).contains($0) }),
                  let size = row[1].integer, size >= 0, let expires = row[2].real else { return nil }
            return .init(key: digest, size: size, expires: expires)
        }
    }
}
