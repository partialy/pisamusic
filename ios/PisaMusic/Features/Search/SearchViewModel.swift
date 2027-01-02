import Foundation
import Observation

@Observable
final class SearchViewModel {
    private let catalog: any MusicCatalogRepository
    private let repository: (any MusicSearchLoading)?
    var query = ""
    var scope: SearchScope = .tracks
    var source: MusicSearchSource = .kugou {
        didSet {
            if !scopes.contains(scope) { scope = .tracks }
            if repository != nil { UserDefaults.standard.set(source.rawValue, forKey: "pisa.search.source") }
        }
    }
    private(set) var submittedQuery: String?
    private(set) var options: [SearchSourceOption] = []
    private(set) var configurationFailed = false
    private(set) var configurationReady = false
    private(set) var hotSearches: [String] = []
    private(set) var hotLoading = false
    private(set) var hotFailed = false
    private(set) var suggestions: [String] = []
    private var suggestionQuery = ""
    private var suggestionsGeneration = UUID()
    private var page: SearchPage?
    private var activeRequest: SearchRequest?
    private var generation = UUID()
    private(set) var isLoading = false
    private(set) var failed = false
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private var routing: CatalogRoutingKey?
    @ObservationIgnored private var hotRequestID = UUID()

    init(catalog: any MusicCatalogRepository, repository: (any MusicSearchLoading)? = nil) {
        self.catalog = catalog
        self.repository = repository
        if repository == nil {
            options = MusicSearchSource.allCases.map {
                .init(source: $0, scopes: [.tracks] + ($0.supportsPlaylists ? [.playlists] : []) + ($0.supportsArtists ? [.artists] : []))
            }
            configurationReady = true
            hotSearches = catalog.hotSearches
        } else if let saved = UserDefaults.standard.string(forKey: "pisa.search.source"), let selection = MusicSearchSource(rawValue: saved) {
            source = selection
        }
    }

    var normalizedQuery: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }
    var showsResults: Bool { !normalizedQuery.isEmpty && normalizedQuery == submittedQuery }
    var scopes: [SearchScope] { options.first(where: { $0.source == source })?.scopes ?? [.tracks] }
    var request: SearchRequest? {
        guard showsResults, configurationReady, !options.isEmpty else { return nil }
        return .init(keyword: normalizedQuery, source: source, scope: scope)
    }
    var results: MusicSearchResults {
        guard activeRequest == request else { return .init() }
        return page?.results ?? .init()
    }
    var hasResultsPage: Bool { activeRequest == request && page != nil }
    var visibleSuggestions: [String] { suggestionQuery == normalizedQuery ? suggestions : [] }
    var nextPage: TrackListNextPage? {
        guard activeRequest == request, let offset = page?.nextOffset else { return nil }
        return .init(offset: offset, isLoading: isLoading, failed: failed, load: { await self.loadMore() })
    }

    func prepare(routing next: CatalogRoutingKey? = nil) async {
        guard let repository else { return }
        if let next, next != routing {
            if routing != nil {
                configurationReady = false
                resetResults()
                suggestionsGeneration = UUID(); suggestions = []
            }
            hotRequestID = UUID(); hotSearches = []; hotLoading = false
            routing = next
        }
        guard !configurationReady else { return }
        configurationFailed = false
        do {
            let available = try await repository.availableSources()
            try Task.checkCancellation()
            options = available
            if !options.contains(where: { $0.source == source }), let first = options.first { source = first.source }
            if !scopes.contains(scope) { scope = .tracks }
            configurationReady = true
        } catch {
            if !Task.isCancelled { configurationFailed = true }
        }
    }

    func loadHotSearches() async {
        guard let repository, hotSearches.isEmpty, !hotLoading, !Task.isCancelled else { return }
        let id = UUID()
        hotRequestID = id
        hotLoading = true
        hotFailed = false
        defer { if hotRequestID == id { hotLoading = false } }
        do {
            let terms = try await repository.hotSearches()
            try Task.checkCancellation()
            guard hotRequestID == id else { return }
            hotSearches = Array(terms.prefix(24))
        } catch {
            if hotRequestID == id, !Task.isCancelled { hotFailed = true }
        }
    }

    func loadSuggestions(_ keyword: String) async {
        let id = UUID()
        suggestionsGeneration = id
        suggestions = []
        suggestionQuery = keyword
        guard !keyword.isEmpty, !showsResults else { return }
        guard let repository else {
            suggestions = catalog.search(keyword, source: source).suggestions
            return
        }
        do {
            try await Task.sleep(for: .milliseconds(220))
            let values = try await repository.suggestions(keyword: keyword)
            try Task.checkCancellation()
            guard suggestionsGeneration == id, normalizedQuery == keyword, !showsResults else { return }
            suggestions = values
        } catch { /* 联想失败仍可直接提交关键词。 */ }
    }

    func load(_ key: SearchRequest?) async {
        guard key == request, !Task.isCancelled else { return }
        guard let key else {
            resetResults()
            return
        }
        if activeRequest != key {
            resetResults()
            activeRequest = key
        }
        if page != nil { return }
        await fetch(key, offset: 0)
    }

    func retry() async {
        guard let request else { return }
        await fetch(request, offset: page?.nextOffset ?? 0)
    }

    private func loadMore() async {
        guard let request, activeRequest == request, let offset = page?.nextOffset else { return }
        await fetch(request, offset: offset)
    }

    private func fetch(_ key: SearchRequest, offset: Int) async {
        guard activeRequest == key else { return }
        if let pending { await pending.value; return }
        guard let repository else {
            page = .init(results: catalog.search(key.keyword, source: key.source), nextOffset: nil)
            return
        }
        let id = generation
        isLoading = true
        failed = false
        let task = Task { [weak self] in
            defer {
                if let self, self.generation == id { self.pending = nil; self.isLoading = false }
            }
            do {
                let response = try await repository.search(key, offset: offset)
                guard let self, self.generation == id, self.request == key, !Task.isCancelled else { return }
                self.page = offset == 0 ? response : self.page?.appending(response)
            } catch {
                if let self, self.generation == id, self.request == key, !Task.isCancelled { self.failed = true }
            }
        }
        pending = task
        await task.value
    }

    private func resetResults() {
        generation = UUID()
        pending?.cancel(); pending = nil
        activeRequest = nil; page = nil
        failed = false; isLoading = false
    }

    @discardableResult
    func submit(_ term: String? = nil) -> String? {
        let value = (term ?? query).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, value.count <= 200 else { return nil }
        query = value
        submittedQuery = value
        scope = .tracks
        return value
    }

    func clear() {
        query = ""
        submittedQuery = nil
        scope = .tracks
        resetResults()
    }
}
