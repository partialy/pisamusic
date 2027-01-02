import Foundation

nonisolated struct TrackSummary: Identifiable, Hashable, Codable, Sendable {
    let id: String
    let title: String
    let artist: String
    let album: String
    let artwork: String
    var duration: TimeInterval
    var qualityLabel: String = "SQ 无损"
    var sourceTag: String? = nil
    var lyrics: [LyricLine] = []
    var remoteArtworkURL: URL? = nil
    var syncSource: String? = nil
    var syncID: String? = nil
    var syncURLParam: String? = nil
    var artworkReference: ArtworkReference? = nil
    var musicServiceExtra: [String: String]? = nil
    var playable: Bool? = nil
    var localMedia: LocalMediaReference? = nil
    var downloadTaskID: String? = nil

    var isLocalMusic: Bool { localMedia != nil || syncSource == "local" || sourceBadge?.source == .local }

    var favoriteSyncKey: String? {
        guard !isLocalMusic, let source = syncSource, let id = syncID, !id.isEmpty else { return nil }
        return "\(source):\(id)"
    }

    var collectionKey: String {
        favoriteSyncKey.map { "source:" + $0 } ?? "track:" + id
    }

    var sourceBadge: MusicSourceBadgeIdentity? { .init(serviceKey: syncSource, legacyTag: sourceTag) }
}

extension TrackSummary {
    nonisolated static func catalogTrack(source: String, id: String, name: String, singer: String, album: String, cover: String?, duration: Double, urlParam: String? = nil, coverSize: ArtworkSizes? = nil, extra: [String: String]? = nil, playable: Bool? = nil, downloadTaskID: String? = nil) -> TrackSummary {
        let source = source.lowercased()
        let label = MusicSource(rawValue: source)?.shortLabel ?? source.uppercased()
        let reference = ArtworkReference(raw: cover, source: source, sizes: coverSize)
        let trackID = downloadTaskID.map { "download-\($0)" } ?? "account-\(source):\(id)"
        return .init(id: trackID, title: name.isEmpty ? "未知歌曲" : name, artist: singer, album: album, artwork: "DefaultTrackCover",
            duration: duration.isFinite ? max(0, duration) : 0, sourceTag: label, remoteArtworkURL: reference.candidates(size: 480).first, syncSource: source, syncID: id, syncURLParam: urlParam, artworkReference: reference, musicServiceExtra: MusicSource(rawValue: source)?.playbackFields(extra), playable: playable, downloadTaskID: downloadTaskID)
    }
}
