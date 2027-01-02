import SwiftUI

enum LibraryPlaylistTab: String, CaseIterable, Identifiable {
    case local = "本地歌单"
    case favorites = "收藏歌单"
    case synced = "同步歌单"

    var id: Self { self }
}

enum LibraryPlaylistDisplayMode: String, CaseIterable {
    case grid, list
}

struct LibraryPlaylistToolbar: View {
    @Binding var tab: LibraryPlaylistTab
    @Binding var query: String
    @Binding var displayMode: LibraryPlaylistDisplayMode
    @Binding var managing: Bool
    let localCount: Int
    let favoriteCount: Int
    var syncedCount: Int? = nil
    let selectedCount: Int
    let onCreate: () -> Void
    let onRemove: () -> Void

    @Namespace private var underline
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 16) {
                tabs
                Spacer(minLength: 4)
                searchField
                    .frame(width: 200)
                displayPicker
                managementButton
                actionButton
            }
            VStack(alignment: .leading, spacing: 12) {
                tabs
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) {
                        searchField
                            .frame(minWidth: 130)
                        displayPicker
                        managementButton
                        actionButton
                    }
                    VStack(alignment: .leading, spacing: 8) {
                        searchField
                        ViewThatFits(in: .horizontal) {
                            HStack(spacing: 8) {
                                displayPicker
                                Spacer(minLength: 0)
                                managementButton
                                actionButton
                            }
                            VStack(alignment: .leading, spacing: 8) {
                                displayPicker
                                managementButton
                                actionButton
                            }
                        }
                    }
                }
            }
        }
    }

    private var tabs: some View {
        HStack(spacing: syncedCount == nil ? 22 : 12) {
            ForEach(LibraryPlaylistTab.allCases.filter { $0 != .synced || syncedCount != nil }) { item in
                Button {
                    withAnimation(reduceMotion ? nil : .snappy(duration: 0.25)) { tab = item }
                } label: {
                    VStack(spacing: 6) {
                        HStack(alignment: .firstTextBaseline, spacing: 5) {
                            Text(item.rawValue)
                                .font(.headline.weight(tab == item ? .bold : .medium))
                                .foregroundStyle(tab == item ? PisaTheme.text : PisaTheme.tertiary)
                            Text(count(for: item).formatted())
                                .font(.caption.weight(.semibold).monospacedDigit())
                                .foregroundStyle(PisaTheme.secondary)
                        }
                        ZStack {
                            Capsule().fill(.clear).frame(width: 24, height: 3)
                            if tab == item {
                                Capsule().fill(PisaTheme.brand)
                                    .frame(width: 24, height: 3)
                                    .matchedGeometryEffect(id: "selected", in: underline)
                            }
                        }
                    }
                    .fixedSize(horizontal: true, vertical: false)
                    .frame(minHeight: 40)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(tab == item ? .isSelected : [])
            }
        }
    }

    private func count(for tab: LibraryPlaylistTab) -> Int {
        switch tab {
        case .local: localCount
        case .favorites: favoriteCount
        case .synced: syncedCount ?? 0
        }
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            PisaIcon("magnifyingglass", size: 16)
                .foregroundStyle(PisaTheme.secondary)
            TextField("筛选歌单...", text: $query)
                .font(.subheadline)
                .autocorrectionDisabled()
                .textFieldStyle(.plain)
                .accessibilityIdentifier("library.playlist.search")
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(PisaTheme.tertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("清除筛选")
            }
        }
        .padding(.horizontal, 12)
        .frame(height: 38)
        .background(PisaTheme.canvas.opacity(0.85), in: Capsule())
        .overlay { Capsule().strokeBorder(PisaTheme.tertiary.opacity(0.22), lineWidth: 1).allowsHitTesting(false) }
    }

    private var displayPicker: some View {
        Picker("歌单展示方式", selection: $displayMode) {
            Image(systemName: "square.grid.2x2").accessibilityLabel("网格").tag(LibraryPlaylistDisplayMode.grid)
            Image(systemName: "list.bullet").accessibilityLabel("列表").tag(LibraryPlaylistDisplayMode.list)
        }
        .pickerStyle(.segmented)
        .frame(width: 80)
        .accessibilityIdentifier("library.playlist.display")
    }

    private var managementButton: some View {
        Button {
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) { managing.toggle() }
        } label: {
            HStack(spacing: 5) {
                PisaIcon(managing ? "checkmark" : "checklist", size: 17)
                Text(managing ? "完成" : "管理")
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(PisaTheme.secondary)
            .padding(.horizontal, 12)
            .frame(height: 38)
            .background(PisaTheme.canvas, in: Capsule())
            .overlay { Capsule().strokeBorder(PisaTheme.tertiary.opacity(0.16), lineWidth: 1).allowsHitTesting(false) }
        }
        .buttonStyle(.plain)
        .fixedSize()
    }

    @ViewBuilder
    private var actionButton: some View {
        if managing {
            Button(action: onRemove) {
                HStack(spacing: 5) {
                    PisaIcon("trash", size: 17)
                    Text(selectedCount > 0 ? "移除 \(selectedCount)" : "移除")
                }
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.white)
                .padding(.horizontal, 12)
                .frame(height: 38)
                .background(FeatureTone.rose.iconGradient, in: Capsule())
                .opacity(selectedCount == 0 ? 0.45 : 1)
            }
            .buttonStyle(.plain)
            .disabled(selectedCount == 0)
            .fixedSize()
        } else if tab != .favorites {
            Button(action: onCreate) {
                Label("新建歌单", systemImage: "plus")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .frame(height: 38)
                    .background(PisaTheme.brand.gradient, in: Capsule())
            }
            .buttonStyle(.plain)
            .fixedSize()
        }
    }
}
