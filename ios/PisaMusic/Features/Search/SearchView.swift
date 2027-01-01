import SwiftUI

struct SearchView: View {
    @State private var model: SearchViewModel
    @Environment(SearchHistoryStore.self) private var history
    @Environment(\.dismiss) private var dismiss
    @Environment(\.horizontalSizeClass) private var sizeClass
    @Environment(\.dockScrollMargin) private var dockScrollMargin
    @FocusState private var isSearchFocused: Bool

    init(catalog: any MusicCatalogRepository, initialQuery: String? = nil) {
        let model = SearchViewModel(catalog: catalog)
        if let initialQuery { model.submit(initialQuery) }
        _model = State(initialValue: model)
    }

    var body: some View {
        VStack(spacing: 0) {
            searchField
                .padding(.horizontal, sizeClass == .regular ? 28 : 16)
                .padding(.vertical, 6)

            if model.showsResults {
                SearchResultsHeader(scope: $model.scope, source: $model.source)
                    .frame(maxWidth: 900)
                    .padding(.horizontal, sizeClass == .regular ? 28 : 16)
            }

            ScrollView {
                Group {
                    if model.normalizedQuery.isEmpty {
                        SearchEntryContent(
                            history: history.recent,
                            hotSearches: model.hotSearches,
                            onSearch: { submit($0) },
                            onClearHistory: { history.clear() }
                        )
                    } else if model.showsResults {
                        SearchResultsView(results: model.results, scope: model.scope)
                    } else {
                        SearchSuggestionsView(query: model.normalizedQuery, suggestions: model.results.suggestions, onSearch: { submit($0) })
                    }
                }
                .frame(maxWidth: 900, alignment: .leading)
                .padding(.horizontal, sizeClass == .regular ? 28 : 16)
                .padding(.vertical, model.showsResults ? 0 : 10)
                .frame(maxWidth: .infinity)
            }
            .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
            .scrollEdgeEffectStyle(.soft, for: .top)
            .scrollEdgeEffectStyle(.soft, for: .bottom)
            .scrollDismissesKeyboard(.interactively)
        }
        .foregroundStyle(PisaTheme.text)
        .background { AmbientBackdrop() }
        .navigationBarBackButtonHidden()
        .toolbarVisibility(.hidden, for: .navigationBar)
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            Button {
                dismiss()
            } label: {
                PisaIcon("chevron.left", size: 26)
                    .foregroundStyle(PisaTheme.text)
                    .frame(width: 34, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回")

            HStack(spacing: 9) {
                PisaIcon("magnifyingglass", size: 22)
                    .foregroundStyle(PisaTheme.tertiary)
                TextField("歌曲、歌手、专辑、歌单", text: $model.query)
                    .font(.subheadline)
                    .focused($isSearchFocused)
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

            Button("搜索") { submit() }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(PisaTheme.brand)
                .disabled(model.normalizedQuery.isEmpty)
        }
        .frame(maxWidth: 900)
    }

    private func submit(_ term: String? = nil) {
        guard let keyword = model.submit(term) else { return }
        history.record(keyword)
        isSearchFocused = false
    }
}
