import Foundation

/// 与 Android 队列历史一样分开保存队列摘要与有序歌曲数据。当前队列与历史复用表结构。
nonisolated struct PlaybackQueueDatabase: Sendable {
    enum Kind: Int64, Sendable { case current = 0, history = 1 }

    let scope: String
    var database: SQLiteStateDatabase = .shared

    func load(_ kind: Kind) throws -> [PlaybackQueueHistoryEntry] {
        try database.read { db in
            let args: [SQLiteValue] = [.text(scope), .integer(kind.rawValue)]
            let headers = try db.query("""
                SELECT id,title,current_index,position,play_mode,created_at,updated_at
                FROM playback_queues WHERE scope=? AND kind=? ORDER BY sort_index
                """, args)
            let items = try db.query("""
                SELECT queue_id,song_json FROM playback_queue_items
                WHERE scope=? AND kind=? ORDER BY queue_id,sort_index
                """, args)
            let decoder = JSONDecoder()
            var songs: [String: [TrackSummary]] = [:]
            var invalid: Set<String> = []
            for item in items {
                guard let id = item[0].text else { continue }
                guard let data = item[1].blob, let song = try? decoder.decode(TrackSummary.self, from: data) else {
                    invalid.insert(id)
                    continue
                }
                songs[id, default: []].append(song)
            }
            return headers.compactMap { row in
                guard let key = row[0].text, !invalid.contains(key), let id = UUID(uuidString: key),
                      let title = row[1].text, let index = row[2].integer.flatMap(Int.init(exactly:)),
                      let position = row[3].real, position.isFinite,
                      let mode = row[4].text.flatMap(PlayMode.init(rawValue:)),
                      let created = row[5].real, let updated = row[6].real,
                      let tracks = songs[key], tracks.indices.contains(index) else { return nil }
                return .init(id: id, title: title, tracks: tracks, currentIndex: index, position: max(0, position),
                             playMode: mode, createdAt: Date(timeIntervalSince1970: created), updatedAt: Date(timeIntervalSince1970: updated))
            }
        }
    }

    func saveHistory(_ entries: [PlaybackQueueHistoryEntry]) {
        database.write { db in
            try db.transaction { try replaceHistory(entries, db: db) }
        }
    }

    private func replaceHistory(_ entries: [PlaybackQueueHistoryEntry], db: SQLiteConnection) throws {
        let rows = try db.query("SELECT id,updated_at FROM playback_queues WHERE scope=? AND kind=1", [.text(scope)])
        let old = Dictionary(rows.compactMap { row -> (String, Double)? in
            guard let id = row[0].text, let updated = row[1].real else { return nil }
            return (id, updated)
        }, uniquingKeysWith: { _, last in last })
        let retained = Set(entries.map { $0.id.uuidString })
        try db.executeMany("DELETE FROM playback_queues WHERE scope=? AND kind=1 AND id=?",
            old.keys.filter { !retained.contains($0) }.map { [.text(scope), .text($0)] })
        for (index, entry) in entries.enumerated() {
            let changed = old[entry.id.uuidString] != entry.updatedAt.timeIntervalSince1970
            try save(entry, kind: .history, index: index, replaceTracks: changed, db: db)
        }
    }

    func saveCurrent(_ entry: PlaybackQueueHistoryEntry, replaceTracks: Bool, history: [PlaybackQueueHistoryEntry]? = nil) {
        database.write { db in
            try db.transaction {
                let existing = try db.query("SELECT id FROM playback_queues WHERE scope=? AND kind=0", [.text(scope)]).first?.first?.text
                if let existing, existing != entry.id.uuidString {
                    try db.execute("DELETE FROM playback_queues WHERE scope=? AND kind=0", [.text(scope)])
                }
                try save(entry, kind: .current, index: 0, replaceTracks: replaceTracks || existing != entry.id.uuidString, db: db)
                if let history { try replaceHistory(history, db: db) }
            }
        }
    }

    private func save(_ entry: PlaybackQueueHistoryEntry, kind: Kind, index: Int, replaceTracks: Bool, db: SQLiteConnection) throws {
        guard entry.tracks.indices.contains(entry.currentIndex), entry.position.isFinite else { return }
        let id = entry.id.uuidString
        let key: [SQLiteValue] = [.text(scope), .integer(kind.rawValue), .text(id)]
        try db.execute("""
            INSERT INTO playback_queues(scope,kind,id,sort_index,title,current_index,position,play_mode,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(scope,kind,id) DO UPDATE SET sort_index=excluded.sort_index,title=excluded.title,
                current_index=excluded.current_index,position=excluded.position,play_mode=excluded.play_mode,updated_at=excluded.updated_at
            """, key + [.integer(Int64(index)), .text(entry.title), .integer(Int64(entry.currentIndex)),
                        .real(entry.position), .text(entry.playMode.rawValue), .real(entry.createdAt.timeIntervalSince1970),
                        .real(entry.updatedAt.timeIntervalSince1970)])
        if replaceTracks {
            try db.execute("DELETE FROM playback_queue_items WHERE scope=? AND kind=? AND queue_id=?", key)
            let encoder = JSONEncoder()
            let rows = try entry.tracks.enumerated().map { index, song in
                key + [.integer(Int64(index)), .text(song.id), .blob(try encoder.encode(song))]
            }
            try db.executeMany("""
                INSERT INTO playback_queue_items(scope,kind,queue_id,sort_index,song_key,song_json) VALUES(?,?,?,?,?,?)
                """, rows)
        }
    }
}
