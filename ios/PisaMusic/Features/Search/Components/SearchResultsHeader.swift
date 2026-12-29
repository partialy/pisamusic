import SwiftUI

struct SearchResultsHeader: View {
    @Binding var scope: SearchScope
    @Binding var source: MusicSearchSource
    var showsSource = true

    private var scopes: [SearchScope] {
        source.supportsArtists ? SearchScope.allCases : [.tracks, .playlists]
    }

    var body: some View {
        HStack(spacing: 20) {
            ForEach(scopes) { item in
                Button {
                    scope = item
                } label: {
                    VStack(spacing: 4) {
                        Text(item.rawValue)
                            .font(.system(size: 16, weight: .semibold))
                            .fixedSize(horizontal: true, vertical: false)
                            .foregroundStyle(scope == item ? PisaTheme.text : PisaTheme.tertiary)
                        Capsule()
                            .fill(scope == item ? PisaTheme.brand : .clear)
                            .frame(width: 20, height: 3)
                    }
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(scope == item ? .isSelected : [])
            }

            Spacer(minLength: 0)

            if showsSource {
                SearchSourceMenu(source: $source)
            }
        }
    }
}

struct SearchSourceMenu: View {
    @Binding var source: MusicSearchSource
    var height: CGFloat = 32

    var body: some View {
        Menu {
            Picker("搜索音源", selection: $source) {
                ForEach(MusicSearchSource.allCases) { item in
                    Text(item.rawValue).tag(item)
                }
            }
        } label: {
            HStack(spacing: 5) {
                SearchSourceBadge(text: source.badge)
                Text(source.rawValue)
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
                PisaIcon("chevron.down", size: 16)
            }
            .foregroundStyle(PisaTheme.secondary)
            .padding(.horizontal, 9)
            .frame(minHeight: height)
            .background(PisaTheme.mutedSurface, in: Capsule())
        }
        .accessibilityLabel("搜索音源，当前" + source.rawValue)
    }
}

struct SearchSourceBadge: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: 10, weight: .bold).monospaced())
            .foregroundStyle(PisaTheme.brand)
            .padding(.horizontal, 4)
            .padding(.vertical, 2)
            .background(PisaTheme.brand.opacity(0.10), in: RoundedRectangle(cornerRadius: 3))
    }
}
