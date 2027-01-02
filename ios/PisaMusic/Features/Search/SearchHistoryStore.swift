import Foundation
import Observation

@Observable
final class SearchHistoryStore {
    private var sample = ["晚风轻轻", "云端漫游", "林间微风"]
    private let persistent: Bool
    private let key = PreferenceKeys.searchHistory(.current)

    init(persistent: Bool = false) { self.persistent = persistent }

    var recent: [String] {
        persistent ? PreferenceStore.shared.value(key) : sample
    }

    func record(_ term: String) {
        var values = recent
        values.removeAll { $0.caseInsensitiveCompare(term) == .orderedSame }
        values.insert(term, at: 0)
        save(Array(values.prefix(12)))
    }

    func remove(_ term: String) {
        var values = recent
        let before = values.count
        values.removeAll { $0.caseInsensitiveCompare(term) == .orderedSame }
        guard values.count != before else { return }
        save(values)
    }

    func clear() { save([]) }

    private func save(_ values: [String]) {
        if persistent { PreferenceStore.shared.set(values, for: key) }
        else { sample = values }
    }
}
