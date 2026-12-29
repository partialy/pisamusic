import Foundation

struct TrackSummary: Identifiable, Hashable, Codable {
    let id: String
    let title: String
    let artist: String
    let album: String
    let artwork: String
    let duration: TimeInterval
    var qualityLabel: String = "SQ 无损"
    var sourceTag: String? = nil
    var lyrics: [LyricLine] = []
}
