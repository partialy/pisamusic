import Foundation

/// 官连及代理的 KG/WY 曲目共用字段映射。
enum CatalogSongMapper {
    static func wy(
        _ row: WYSongDTO,
        fallbackID: String? = nil,
        fallbackName: String? = nil,
        fallbackCover: String? = nil
    ) -> TrackSummary? {
        guard let id = row.id?.positiveDecimalString ?? fallbackID,
              let title = nonEmpty(row.name) ?? fallbackName else { return nil }
        let album = row.al ?? row.album
        let artists = (row.ar ?? row.artists ?? []).compactMap { nonEmpty($0.name) }.joined(separator: "、")
        let cover = nonEmpty(album?.picUrl) ?? fallbackCover
        let durationMs = row.dt?.value ?? row.duration?.value ?? 0
        return TrackSummary.catalogTrack(
            source: "wy", id: id, name: title, singer: artists, album: nonEmpty(album?.name) ?? "",
            cover: cover, duration: durationMs / 1000
        )
    }

    /// 映射酷狗歌单曲目（对齐 Android `KgPlaylistTrackRow.toSongInfoOrNull`；`timelen` 单位为毫秒，需除以 1000）。
    static func kgPlaylist(_ row: KGPlaylistTrackRowDTO) -> TrackSummary? {
        guard let hash = nonEmpty(row.hash),
              NativeMusicCrypto.isHex32(hash),
              let rawName = nonEmpty(row.name) else { return nil }
        let fromSingers = (row.singerinfo ?? []).compactMap { nonEmpty($0.name) }
        let artist: String
        let title: String
        if !fromSingers.isEmpty {
            artist = fromSingers.joined(separator: "、")
            if let range = rawName.range(of: " - ") {
                let suffix = rawName[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
                title = suffix.isEmpty ? rawName : suffix
            } else {
                title = rawName
            }
        } else if let range = rawName.range(of: " - ") {
            artist = rawName[..<range.lowerBound].trimmingCharacters(in: .whitespacesAndNewlines)
            let suffix = rawName[range.upperBound...].trimmingCharacters(in: .whitespacesAndNewlines)
            title = suffix.isEmpty ? rawName : suffix
        } else {
            artist = ""
            title = rawName
        }
        let mixID = row.mixsongid?.positiveDecimalString
        let albumID = row.albumId?.nonEmpty
        var extra: [String: String] = [:]
        if let albumID { extra["album_id"] = albumID }
        if let mixID { extra["album_audio_id"] = mixID }
        return TrackSummary.catalogTrack(
            source: "kg", id: hash, name: title, singer: artist,
            album: nonEmpty(row.albuminfo?.name) ?? "",
            cover: nonEmpty(row.cover),
            duration: max(0, (row.timelen?.value ?? 0) / 1000),
            urlParam: mixID, extra: extra.isEmpty ? nil : extra
        )
    }

    private static func nonEmpty(_ value: String?) -> String? {
        guard let value else { return nil }
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}
