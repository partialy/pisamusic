import Foundation

struct TrackSummary: Identifiable, Hashable, Codable {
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
}
