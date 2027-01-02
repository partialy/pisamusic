import Foundation

nonisolated struct TrackAddResult: Sendable {
    var added = 0
    var existing = 0
    var unavailable = 0
}
