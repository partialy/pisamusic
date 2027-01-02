import Foundation

/// 下载任务与本地曲库在线身份关联表，全部读写走 `SQLiteStateDatabase` 串行队列。
nonisolated struct DownloadTaskDatabase: Sendable {
    static let shared = DownloadTaskDatabase(database: .shared)
    let database: SQLiteStateDatabase

    private static let taskColumns = """
        id,environment,source,song_id,title,artist,album,cover_url,duration,quality_key,quality_label,extra_json,
        status,progress,downloaded_bytes,total_bytes,error_message,pause_reason,batch_id,protocol_version,
        actual_source,actual_song_id,actual_quality_key,resource_identity,downgraded,
        resume_etag,resume_last_modified,resume_total_bytes,staging_file,relative_path,lyric_relative_path,file_size,
        created_at,updated_at,completed_at,batch_owner
        """

    func list(environment: String) async throws -> [DownloadTaskRecord] {
        try await database.perform { db in
            let rows = try db.query(
                "SELECT \(Self.taskColumns) FROM download_tasks WHERE environment=? ORDER BY created_at DESC, id DESC",
                [.text(environment)]
            )
            return rows.compactMap(Self.task(from:))
        }
    }

    func update(_ tasks: [DownloadTaskRecord]) {
        guard !tasks.isEmpty else { return }
        database.write { db in
            try db.transaction {
                for task in tasks where try Self.exists(task.id, db: db) { try Self.upsertSync(task, db: db) }
            }
        }
    }

    func upsertMany(_ tasks: [DownloadTaskRecord]) async throws {
        guard !tasks.isEmpty else { return }
        try await database.perform { db in
            try db.transaction {
                for task in tasks { try Self.upsertSync(task, db: db) }
            }
        }
    }

    func delete(ids: [String], filePaths: [String]) {
        guard !ids.isEmpty else { return }
        database.write { db in
            try db.transaction {
                try db.executeMany("DELETE FROM download_tasks WHERE id=?", ids.map { [.text($0)] })
                try db.executeMany("DELETE FROM local_music_links WHERE relative_path=?", filePaths.map { [.text($0)] })
            }
        }
    }

    func complete(_ task: DownloadTaskRecord, link: LocalMusicLinkRecord) async throws {
        try await database.perform { db in
            try db.transaction {
                let status = try db.query("SELECT status FROM download_tasks WHERE id=?", [.text(task.id)]).first?.first?.text
                guard status == DownloadTaskStatus.processing.rawValue else { throw CancellationError() }
                try Self.upsertSync(task, db: db)
                try Self.upsertLink(link, db: db)
            }
        }
    }

    private static func exists(_ id: String, db: SQLiteConnection) throws -> Bool {
        try !db.query("SELECT 1 FROM download_tasks WHERE id=?", [.text(id)]).isEmpty
    }

    private static func upsertLink(_ link: LocalMusicLinkRecord, db: SQLiteConnection) throws {
        try db.execute("""
                INSERT INTO local_music_links(relative_path,source,song_id,quality_key,quality_label,task_id,updated_at)
                VALUES(?,?,?,?,?,?,?)
                ON CONFLICT(relative_path) DO UPDATE SET
                    source=excluded.source,song_id=excluded.song_id,quality_key=excluded.quality_key,
                    quality_label=excluded.quality_label,task_id=excluded.task_id,updated_at=excluded.updated_at
                """, [
                .text(link.relativePath), .text(link.source), .text(link.songID),
                link.qualityKey.map(SQLiteValue.text) ?? .null,
                link.qualityLabel.map(SQLiteValue.text) ?? .null,
                link.taskID.map(SQLiteValue.text) ?? .null,
                .real(link.updatedAt.timeIntervalSince1970)
        ])
    }

    func findLinks(source: String, songID: String) async throws -> [LocalMusicLinkRecord] {
        try await database.perform { db in
            let rows = try db.query(
                "SELECT relative_path,source,song_id,quality_key,quality_label,task_id,updated_at FROM local_music_links WHERE source=? AND song_id=? ORDER BY updated_at DESC",
                [.text(source.lowercased()), .text(songID)]
            )
            return rows.compactMap(Self.link(from:))
        }
    }

    func completedTask(id: String, source: String, songID: String, environment: APIEnvironment) async throws -> DownloadTaskRecord? {
        try await database.perform { db in
            try db.query("""
                SELECT \(Self.taskColumns) FROM download_tasks
                WHERE id=? AND environment=? AND source=? AND song_id=? AND status='completed'
                """, [.text(id), .text(environment.rawValue), .text(source.lowercased()), .text(songID)])
                .first.flatMap(Self.task(from:))
        }
    }

    func deleteLink(relativePath: String) {
        database.write { db in
            try db.execute("DELETE FROM local_music_links WHERE relative_path=?", [.text(relativePath)])
        }
    }

    func deleteLinks(relativePaths: [String]) {
        guard !relativePaths.isEmpty else { return }
        database.write { db in
            try db.executeMany("DELETE FROM local_music_links WHERE relative_path=?", relativePaths.map { [.text($0)] })
        }
    }

    private static func upsertSync(_ task: DownloadTaskRecord, db: SQLiteConnection) throws {
        let extraData = task.extra.flatMap { $0.isEmpty ? nil : try? JSONEncoder().encode($0) }
        try db.execute("""
            INSERT INTO download_tasks(\(taskColumns))
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            ON CONFLICT(id) DO UPDATE SET
                title=excluded.title,artist=excluded.artist,album=excluded.album,cover_url=excluded.cover_url,
                duration=excluded.duration,quality_key=excluded.quality_key,quality_label=excluded.quality_label,
                extra_json=excluded.extra_json,status=excluded.status,progress=excluded.progress,
                downloaded_bytes=excluded.downloaded_bytes,total_bytes=excluded.total_bytes,
                error_message=excluded.error_message,pause_reason=excluded.pause_reason,
                batch_id=excluded.batch_id,protocol_version=excluded.protocol_version,
                actual_source=excluded.actual_source,actual_song_id=excluded.actual_song_id,
                actual_quality_key=excluded.actual_quality_key,resource_identity=excluded.resource_identity,
                downgraded=excluded.downgraded,resume_etag=excluded.resume_etag,
                resume_last_modified=excluded.resume_last_modified,resume_total_bytes=excluded.resume_total_bytes,
                staging_file=excluded.staging_file,relative_path=excluded.relative_path,
                lyric_relative_path=excluded.lyric_relative_path,file_size=excluded.file_size,
                updated_at=excluded.updated_at,completed_at=excluded.completed_at,batch_owner=excluded.batch_owner
            """, [
            .text(task.id), .text(task.environment), .text(task.source), .text(task.songID),
            .text(task.title), .text(task.artist), .text(task.album),
            task.coverURL.map(SQLiteValue.text) ?? .null,
            .real(task.duration), .text(task.qualityKey),
            task.qualityLabel.map(SQLiteValue.text) ?? .null,
            extraData.map(SQLiteValue.blob) ?? .null,
            .text(task.status.rawValue), .real(task.progress),
            .integer(task.downloadedBytes), .integer(task.totalBytes),
            task.errorMessage.map(SQLiteValue.text) ?? .null,
            task.pauseReason.map(SQLiteValue.text) ?? .null,
            task.batchID.map(SQLiteValue.text) ?? .null,
            .integer(Int64(task.protocolVersion)),
            task.actualSource.map(SQLiteValue.text) ?? .null,
            task.actualSongID.map(SQLiteValue.text) ?? .null,
            task.actualQualityKey.map(SQLiteValue.text) ?? .null,
            task.resourceIdentity.map(SQLiteValue.text) ?? .null,
            .integer(task.downgraded ? 1 : 0),
            task.resumeETag.map(SQLiteValue.text) ?? .null,
            task.resumeLastModified.map(SQLiteValue.text) ?? .null,
            task.resumeTotalBytes.map(SQLiteValue.integer) ?? .null,
            task.stagingFile.map(SQLiteValue.text) ?? .null,
            task.relativePath.map(SQLiteValue.text) ?? .null,
            task.lyricRelativePath.map(SQLiteValue.text) ?? .null,
            task.fileSize.map(SQLiteValue.integer) ?? .null,
            .real(task.createdAt.timeIntervalSince1970),
            .real(task.updatedAt.timeIntervalSince1970),
            task.completedAt.map { .real($0.timeIntervalSince1970) } ?? .null,
            task.batchOwner.map(SQLiteValue.text) ?? .null
        ])
    }

    private static func task(from row: [SQLiteValue]) -> DownloadTaskRecord? {
        guard row.count >= 36,
              let id = row[0].text, let env = row[1].text, let source = row[2].text, let songID = row[3].text,
              let title = row[4].text, let artist = row[5].text, let album = row[6].text,
              let duration = row[8].real, let qualityKey = row[9].text,
              let statusRaw = row[12].text, let status = DownloadTaskStatus(rawValue: statusRaw),
              let progress = row[13].real, let downloaded = row[14].integer, let total = row[15].integer,
              let protocolVersion = row[19].integer,
              let created = row[32].real, let updated = row[33].real else { return nil }
        let extra = row[11].blob.flatMap { try? JSONDecoder().decode([String: String].self, from: $0) }
        return DownloadTaskRecord(
            id: id, environment: env, source: source, songID: songID,
            title: title, artist: artist, album: album, coverURL: row[7].text,
            duration: duration, qualityKey: qualityKey, qualityLabel: row[10].text, extra: extra,
            status: status, progress: progress, downloadedBytes: downloaded, totalBytes: total,
            errorMessage: row[16].text, pauseReason: row[17].text, batchID: row[18].text,
            protocolVersion: Int(protocolVersion),
            actualSource: row[20].text, actualSongID: row[21].text, actualQualityKey: row[22].text,
            resourceIdentity: row[23].text, downgraded: row[24].integer == 1,
            resumeETag: row[25].text, resumeLastModified: row[26].text, resumeTotalBytes: row[27].integer,
            stagingFile: row[28].text, relativePath: row[29].text, lyricRelativePath: row[30].text,
            fileSize: row[31].integer,
            createdAt: Date(timeIntervalSince1970: created),
            updatedAt: Date(timeIntervalSince1970: updated),
            completedAt: row[34].real.map(Date.init(timeIntervalSince1970:)),
            batchOwner: row[35].text
        )
    }

    private static func link(from row: [SQLiteValue]) -> LocalMusicLinkRecord? {
        guard row.count >= 7,
              let relative = row[0].text, let source = row[1].text, let songID = row[2].text,
              let updated = row[6].real else { return nil }
        return LocalMusicLinkRecord(
            relativePath: relative, source: source, songID: songID,
            qualityKey: row[3].text, qualityLabel: row[4].text, taskID: row[5].text,
            updatedAt: Date(timeIntervalSince1970: updated)
        )
    }
}
