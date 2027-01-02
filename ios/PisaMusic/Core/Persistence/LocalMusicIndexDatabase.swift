import Foundation

/// 本地歌曲元数据和排除记录使用关系表，变更在单一事务中提交。
nonisolated struct LocalMusicIndexDatabase: Sendable {
    let database: SQLiteStateDatabase

    func load() throws -> LocalLibrarySnapshot {
        try database.read { db in
            let rows = try db.query("""
                SELECT path,id,format,size,bitrate,sample_rate,bit_depth,has_lyrics,title,artist,album,duration,modified,artwork_id
                FROM local_music ORDER BY sort_index
                """)
            let records = rows.compactMap { row -> LocalMediaRecord? in
                guard let path = row[0].text, let id = row[1].text, let format = row[2].text, let size = row[3].integer,
                      let title = row[8].text, let artist = row[9].text, let album = row[10].text,
                      let duration = row[11].real, let modified = row[12].real else { return nil }
                let media = LocalMediaReference(relativePath: path, format: format, size: size,
                    bitrate: row[4].integer.flatMap(Int.init(exactly:)), sampleRate: row[5].integer.flatMap(Int.init(exactly:)),
                    bitDepth: row[6].integer.flatMap(Int.init(exactly:)), hasLyrics: row[7].integer == 1)
                return .init(id: id, media: media, title: title, artist: artist, album: album, duration: duration,
                             modified: Date(timeIntervalSince1970: modified), artworkID: row[13].text)
            }
            let excluded = Set(try db.query("SELECT path FROM local_music_excluded").compactMap { $0.first?.text })
            return .init(records: records, excluded: excluded)
        }
    }

    func save(_ snapshot: LocalLibrarySnapshot, previous: LocalLibrarySnapshot) throws {
        try database.read { db in
            try db.transaction {
                let current = Set(snapshot.records.map { $0.media.relativePath })
                let old = Dictionary(previous.records.enumerated().map { ($0.element.media.relativePath, ($0.offset, $0.element)) },
                                     uniquingKeysWith: { first, _ in first })
                try db.executeMany("DELETE FROM local_music WHERE path=?", old.keys.filter { !current.contains($0) }.map { [.text($0)] })
                let modified = snapshot.records.enumerated().filter { index, record in
                    guard let existing = old[record.media.relativePath] else { return true }
                    return existing.0 != index || existing.1 != record
                }
                try db.executeMany("""
                    INSERT INTO local_music(path,sort_index,id,format,size,bitrate,sample_rate,bit_depth,has_lyrics,title,artist,album,duration,modified,artwork_id)
                    VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    ON CONFLICT(path) DO UPDATE SET sort_index=excluded.sort_index,id=excluded.id,format=excluded.format,
                        size=excluded.size,bitrate=excluded.bitrate,sample_rate=excluded.sample_rate,bit_depth=excluded.bit_depth,
                        has_lyrics=excluded.has_lyrics,title=excluded.title,artist=excluded.artist,album=excluded.album,
                        duration=excluded.duration,modified=excluded.modified,artwork_id=excluded.artwork_id
                    """, modified.map { index, record in values(record, index: index) })
                try db.executeMany("DELETE FROM local_music_excluded WHERE path=?", previous.excluded.subtracting(snapshot.excluded).map { [.text($0)] })
                try db.executeMany("INSERT OR IGNORE INTO local_music_excluded(path) VALUES(?)", snapshot.excluded.subtracting(previous.excluded).map { [.text($0)] })
            }
        }
    }

    private func values(_ record: LocalMediaRecord, index: Int) -> [SQLiteValue] {
        let media = record.media
        return [.text(media.relativePath), .integer(Int64(index)), .text(record.id), .text(media.format), .integer(media.size),
                media.bitrate.map { .integer(Int64($0)) } ?? .null, media.sampleRate.map { .integer(Int64($0)) } ?? .null,
                media.bitDepth.map { .integer(Int64($0)) } ?? .null, .integer(media.hasLyrics ? 1 : 0), .text(record.title),
                .text(record.artist), .text(record.album), .real(record.duration), .real(record.modified.timeIntervalSince1970),
                record.artworkID.map(SQLiteValue.text) ?? .null]
    }
}
