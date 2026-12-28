import Foundation
import Observation

@Observable
final class SearchHistoryStore {
    private(set) var recent = ["晚风轻轻", "云端漫游", "林间微风"]

    func record(_ term: String) {
        recent.removeAll { $0.caseInsensitiveCompare(term) == .orderedSame }
        recent.insert(term, at: 0)
        if recent.count > 12 {
            recent = Array(recent.prefix(12))
        }
    }

    func clear() {
        recent.removeAll()
    }
}
