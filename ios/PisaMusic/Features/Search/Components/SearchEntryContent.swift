import SwiftUI

struct SearchEntryContent: View {
    let history: [String]
    let hotSearches: [String]
    var hotLoading = false
    var hotFailed = false
    var onRetryHot: () -> Void = {}
    let onSearch: (String) -> Void
    let onClearHistory: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text("搜索历史")
                        .font(.headline.bold())
                    Spacer()
                    if !history.isEmpty {
                        Button(action: onClearHistory) {
                            Label { Text("清除") } icon: { PisaIcon("trash", size: 17) }
                        }
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                }
                if history.isEmpty {
                    Text("暂无搜索历史")
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                } else {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 8)], alignment: .leading, spacing: 8) {
                        ForEach(history, id: \.self) { term in
                            Button { onSearch(term) } label: {
                                Text(term)
                                    .font(.subheadline)
                                    .foregroundStyle(PisaTheme.text)
                                    .lineLimit(1)
                                    .frame(maxWidth: .infinity, minHeight: 36)
                                    .background(PisaTheme.mutedSurface, in: Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }

            VStack(alignment: .leading, spacing: 12) {
                DashboardSectionHeader(title: "热门搜索", tone: .rose)
                if hotLoading {
                    ProgressView().frame(maxWidth: .infinity, minHeight: 48)
                } else if hotFailed {
                    Button("加载失败，重试", action: onRetryHot).font(.subheadline)
                } else if hotSearches.isEmpty {
                    Text("暂无热门搜索").font(.subheadline).foregroundStyle(PisaTheme.secondary)
                }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 150), spacing: 14)], alignment: .leading, spacing: 8) {
                    ForEach(Array(hotSearches.enumerated()), id: \.offset) { index, term in
                        Button { onSearch(term) } label: {
                            HStack(spacing: 10) {
                                Text("\(index + 1)")
                                    .font(.subheadline.weight(.bold).monospacedDigit())
                                    .foregroundStyle(index < 3 ? FeatureTone.rose.accent : PisaTheme.tertiary)
                                    .frame(width: 20, alignment: .leading)
                                Text(term)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(PisaTheme.text)
                                    .lineLimit(1)
                                Spacer(minLength: 0)
                            }
                            .frame(minHeight: 44)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }
}

struct SearchSuggestionsView: View {
    let query: String
    let suggestions: [String]
    let onSearch: (String) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            suggestion(text: query, subtitle: "搜索“\(query)”", symbol: "magnifyingglass")

            ForEach(suggestions.filter { $0 != query }, id: \.self) { term in
                suggestion(text: term, subtitle: term, symbol: "magnifyingglass")
            }
        }
    }

    private func suggestion(text: String, subtitle: String, symbol: String) -> some View {
        Button { onSearch(text) } label: {
            HStack(spacing: 14) {
                PisaIcon(symbol, size: 22)
                    .foregroundStyle(PisaTheme.tertiary)
                    .frame(width: 24)
                Text(subtitle)
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.text)
                    .lineLimit(1)
                Spacer()
                PisaIcon("arrow.up.left", size: 17)
                    .foregroundStyle(PisaTheme.tertiary)
            }
            .frame(minHeight: 46)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}
