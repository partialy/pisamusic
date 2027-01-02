import SwiftUI
import UIKit

struct SearchView: View {
    private struct SuggestionKey: Hashable {
        let keyword: String
        let routing: CatalogRoutingKey?
    }
    @Environment(\.bootstrapStore) private var bootstrapStore
    private enum Placement {
        case pushed
        case tab
        case compactTab(onBack: () -> Void)
    }

    @State private var model: SearchViewModel
    @State private var isEditingTab = false
    private let placement: Placement
    @Environment(SearchHistoryStore.self) private var history
    @Environment(\.dismiss) private var dismiss
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dockScrollMargin) private var dockScrollMargin
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @FocusState private var isSearchFocused: Bool

    init(catalog: any MusicCatalogRepository, repository: (any MusicSearchLoading)? = nil, initialQuery: String? = nil) {
        let model = SearchViewModel(catalog: catalog, repository: repository)
        if let initialQuery { model.submit(initialQuery) }
        _model = State(initialValue: model)
        placement = .pushed
    }

    init(tabModel: SearchViewModel, onBack: (() -> Void)? = nil) {
        _model = State(initialValue: tabModel)
        placement = onBack.map { .compactTab(onBack: $0) } ?? .tab
    }

    private var isSearchTab: Bool {
        if case .tab = placement { return true }
        return false
    }

    var body: some View {
        let request = model.request
        VStack(spacing: 0) {
            searchField
                .padding(.horizontal, sizeClass == .regular ? 28 : 16)
                .padding(.top, isEditingTab ? 2 : 6)
                .padding(.bottom, 6)

            if model.showsResults {
                SearchResultsHeader(scope: $model.scope, source: $model.source, scopes: model.scopes, options: model.options, showsSource: !isSearchTab)
                    .frame(maxWidth: 900)
                    .padding(.horizontal, sizeClass == .regular ? 28 : 16)
            }

            ScrollView {
                Group {
                    if model.normalizedQuery.isEmpty {
                        SearchEntryContent(
                            history: history.recent,
                            hotSearches: model.hotSearches,
                            hotLoading: model.hotLoading, hotFailed: model.hotFailed,
                            onRetryHot: { Task { await model.loadHotSearches() } },
                            onSearch: { submit($0) },
                            onClearHistory: { history.clear() },
                            onRemoveHistory: { history.remove($0) }
                        )
                    } else if model.showsResults {
                        resultContent
                    } else {
                        SearchSuggestionsView(query: model.normalizedQuery, suggestions: model.visibleSuggestions, onSearch: { submit($0) })
                    }
                }
                .frame(maxWidth: 900, alignment: .leading)
                .padding(.horizontal, sizeClass == .regular ? 28 : 16)
                .padding(.vertical, model.showsResults ? 0 : 10)
                .frame(maxWidth: .infinity)
            }
            .id(request)
            .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
            .scrollEdgeEffectStyle(.soft, for: .top)
            .scrollEdgeEffectStyle(.soft, for: .bottom)
            .scrollDismissesKeyboard(.interactively)
        }
        .task(id: bootstrapStore?.catalogRoutingKey) {
            await model.prepare(routing: bootstrapStore?.catalogRoutingKey)
            await model.loadHotSearches()
        }
        .task(id: request) { await model.load(request) }
        .task(id: SuggestionKey(keyword: model.showsResults ? "" : model.normalizedQuery, routing: bootstrapStore?.catalogRoutingKey)) {
            await model.loadSuggestions(model.showsResults ? "" : model.normalizedQuery)
        }
        .foregroundStyle(PisaTheme.text)
        .background { AmbientBackdrop() }
        .navigationBarBackButtonHidden()
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(.hidden, for: .navigationBar)
        .toolbar {
            if isSearchTab && !isEditingTab { RootToolbar() }
        }
        .toolbarVisibility(isSearchTab && !isEditingTab ? .automatic : .hidden, for: .navigationBar)
        .toolbarVisibility(isEditingTab ? .hidden : .automatic, for: .tabBar)
        .onChange(of: isSearchFocused) { _, focused in
            guard isSearchTab else { return }
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.32)) {
                isEditingTab = focused
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardDidHideNotification)) { _ in
            // iPad 键盘的收起键可能仍保留输入焦点，同步恢复顶部导航。
            guard isSearchTab, isEditingTab else { return }
            isSearchFocused = false
        }
        .onDisappear {
            if isSearchTab {
                isSearchFocused = false
                isEditingTab = false
            }
        }
    }

    @ViewBuilder
    private var resultContent: some View {
        if model.configurationFailed {
            CatalogLoadFeedback(title: "音源", failed: true) { await model.prepare() }
        } else if !model.configurationReady {
            ProgressView("正在加载音源…").frame(maxWidth: .infinity, minHeight: 100)
        } else if model.options.isEmpty {
            ContentUnavailableView("暂无可用音源", systemImage: "magnifyingglass")
        } else if model.hasResultsPage {
            SearchResultsView(results: model.results, scope: model.scope, nextPage: model.nextPage)
        } else if model.failed {
            CatalogLoadFeedback(title: "搜索结果", failed: true) { await model.retry() }
        } else {
            ProgressView("正在搜索…").frame(maxWidth: .infinity, minHeight: 100)
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            searchLeadingControl

            HStack(spacing: 9) {
                PisaIcon("magnifyingglass", size: 22)
                    .foregroundStyle(PisaTheme.tertiary)
                TextField("歌曲、歌手、歌单", text: $model.query)
                    .font(.subheadline)
                    .focused($isSearchFocused)
                    .accessibilityIdentifier("search.input")
                    .submitLabel(.search)
                    .onSubmit { submit() }
                    .autocorrectionDisabled()
                if !model.query.isEmpty {
                    Button {
                        model.clear()
                        isSearchFocused = true
                    } label: {
                        PisaIcon("xmark.circle.fill", size: 22)
                            .foregroundStyle(PisaTheme.tertiary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("清空搜索")
                }
            }
            .padding(.horizontal, 14)
            .frame(minHeight: 40)
            .background(PisaTheme.mutedSurface, in: Capsule())

            Button(isEditingTab && model.normalizedQuery.isEmpty ? "完成" : "搜索") {
                if model.normalizedQuery.isEmpty {
                    isSearchFocused = false
                } else {
                    submit()
                }
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(PisaTheme.brand)
            .disabled((model.normalizedQuery.isEmpty && !isEditingTab) || model.normalizedQuery.count > 200)
        }
        .frame(maxWidth: 900)
    }

    @ViewBuilder
    private var searchLeadingControl: some View {
        switch placement {
        case .pushed, .compactTab:
            Button {
                if case let .compactTab(onBack) = placement {
                    onBack()
                } else {
                    dismiss()
                }
            } label: {
                PisaIcon("chevron.left", size: 26)
                    .foregroundStyle(PisaTheme.text)
                    .frame(width: 34, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回")
        case .tab:
            if isEditingTab || model.showsResults {
                SearchSourceMenu(source: $model.source, options: model.options, height: 40)
                    .transition(.opacity)
            }
        }
    }

    private func submit(_ term: String? = nil) {
        guard let keyword = model.submit(term) else { return }
        history.record(keyword)
        isSearchFocused = false
    }
}
