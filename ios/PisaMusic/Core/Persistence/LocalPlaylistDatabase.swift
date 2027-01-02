import Foundation

nonisolated struct LocalPlaylistInfo: Sendable {
    let id: String
    let title: String
    let count: Int
    let cover: TrackSummary?
}

nonisolated enum LocalPlaylistError: LocalizedError {
    case invalidTitle, missing, changed, busy, readFailed, writeFailed
    var errorDescription: String? {
        switch self {
        case .invalidTitle: "请输入 1 至 100 个字符的歌单名称"
        case .missing: "歌单已移除"
        case .changed: "歌单曲目已变化，请重新打开排序"
        case .busy: "歌单正在保存，请稍后重试"
        case .readFailed: "无法读取本地歌单，请重试"
        case .writeFailed: "无法保存本地歌单，请重试"
        }
    }
}

nonisolated struct LocalPlaylistDatabase: Sendable {
    var database: SQLiteStateDatabase = .shared

    private static let summaryQuery = """
        SELECT p.id,p.title,
            (SELECT COUNT(*) FROM local_playlist_items WHERE playlist_id=p.id),
            (SELECT song_json FROM local_playlist_items WHERE playlist_id=p.id ORDER BY sort_index LIMIT 1)
        FROM local_playlists p
        """

    func list() async throws -> [LocalPlaylistInfo] {
        try await database.perform { db in
            try db.query(Self.summaryQuery + " ORDER BY p.created_at DESC,p.id").compactMap(Self.info)
        }
    }

    func tracks(_ id: String) async throws -> [TrackSummary] {
        try await database.perform { db in
            let decoder = JSONDecoder()
            return try db.query("SELECT song_json FROM local_playlist_items WHERE playlist_id=? ORDER BY sort_index", [.text(id)])
                .compactMap { $0.first?.blob }.map { try decoder.decode(TrackSummary.self, from: $0) }
        }
    }

    func create(title: String, tracks: [TrackSummary]) async throws -> (LocalPlaylistInfo, TrackAddResult) {
        let name = try Self.validTitle(title)
        let id = "local-" + UUID().uuidString.lowercased()
        return try await database.perform { db in
            try db.transaction {
                try db.execute("INSERT INTO local_playlists(id,title,created_at) VALUES(?,?,?)",
                               [.text(id), .text(name), .real(Date().timeIntervalSince1970)])
                let result = try Self.insert(tracks, into: id, db: db)
                return (try Self.summary(id, db: db), result)
            }
        }
    }

    func append(_ tracks: [TrackSummary], to id: String) async throws -> (LocalPlaylistInfo, TrackAddResult) {
        try await database.perform { db in
            try db.transaction {
                _ = try Self.summary(id, db: db)
                let result = try Self.insert(tracks, into: id, db: db)
                return (try Self.summary(id, db: db), result)
            }
        }
    }

    func rename(_ id: String, title: String) async throws -> LocalPlaylistInfo {
        let name = try Self.validTitle(title)
        return try await database.perform { db in
            try db.transaction {
                try db.execute("UPDATE local_playlists SET title=? WHERE id=?", [.text(name), .text(id)])
                return try Self.summary(id, db: db)
            }
        }
    }

    func delete(_ ids: [String]) async throws {
        try await database.perform { db in
            try db.transaction {
                try db.executeMany("DELETE FROM local_playlists WHERE id=?", ids.map { [.text($0)] })
            }
        }
    }

    func remove(_ keys: Set<String>, from id: String) async throws -> LocalPlaylistInfo {
        try await database.perform { db in
            try db.transaction {
                try db.executeMany("DELETE FROM local_playlist_items WHERE playlist_id=? AND track_key=?",
                                   keys.map { [.text(id), .text($0)] })
                return try Self.summary(id, db: db)
            }
        }
    }

    func reorder(_ keys: [String], in id: String) async throws -> LocalPlaylistInfo {
        try await database.perform { db in
            try db.transaction {
                let current = try Self.keys(id, db: db)
                guard current.count == keys.count, Set(keys) == Set(current) else { throw LocalPlaylistError.changed }
                try db.executeMany("UPDATE local_playlist_items SET sort_index=? WHERE playlist_id=? AND track_key=?",
                                   keys.enumerated().map { [.integer(Int64($0.offset)), .text(id), .text($0.element)] })
                return try Self.summary(id, db: db)
            }
        }
    }

    private static func insert(_ tracks: [TrackSummary], into id: String, db: SQLiteConnection) throws -> TrackAddResult {
        var seen = Set(try keys(id, db: db))
        let existingCount = seen.count
        let start = try db.query("SELECT COALESCE(MAX(sort_index),-1) FROM local_playlist_items WHERE playlist_id=?",
                                 [.text(id)]).first?.first?.integer ?? -1
        let encoder = JSONEncoder()
        let new = tracks.filter { seen.insert($0.collectionKey).inserted }
        try db.executeMany("INSERT INTO local_playlist_items(playlist_id,track_key,sort_index,song_json) VALUES(?,?,?,?)",
            try new.enumerated().map { offset, track in
                [.text(id), .text(track.collectionKey), .integer(start + Int64(offset) + 1), .blob(try encoder.encode(track))]
            })
        return .init(added: seen.count - existingCount, existing: tracks.count - new.count)
    }

    private static func keys(_ id: String, db: SQLiteConnection) throws -> [String] {
        try db.query("SELECT track_key FROM local_playlist_items WHERE playlist_id=?", [.text(id)]).compactMap { $0.first?.text }
    }

    private static func summary(_ id: String, db: SQLiteConnection) throws -> LocalPlaylistInfo {
        guard let row = try db.query(summaryQuery + " WHERE p.id=?", [.text(id)]).first, let info = info(row) else {
            throw LocalPlaylistError.missing
        }
        return info
    }

    private static func info(_ row: [SQLiteValue]) -> LocalPlaylistInfo? {
        guard let id = row[0].text, let title = row[1].text, let count = row[2].integer else { return nil }
        let cover = row[3].blob.flatMap { try? JSONDecoder().decode(TrackSummary.self, from: $0) }
        return .init(id: id, title: title, count: Int(count), cover: cover)
    }

    static func validTitle(_ title: String) throws -> String {
        let name = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard (1...100).contains(name.count) else { throw LocalPlaylistError.invalidTitle }
        return name
    }
}
