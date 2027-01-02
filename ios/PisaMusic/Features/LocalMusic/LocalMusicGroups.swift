import SwiftUI

struct LocalMusicGroupArtwork: View {
    let group: LocalMusicGroup

    var body: some View {
        if group.key.category == .folders {
            RoundedRectangle(cornerRadius: 8)
                .fill(FeatureTone.sky.surface)
                .overlay {
                    PisaIcon("iphone", size: 26)
                        .foregroundStyle(PisaTheme.brand)
                }
                .accessibilityHidden(true)
        } else {
            MusicArtworkView(asset: group.tracks.first?.artwork ?? "DefaultTrackCover", cornerRadius: 8, remoteURL: group.tracks.first?.remoteArtworkURL, reference: group.tracks.first?.artworkReference)
        }
    }
}

struct LocalMusicGroups: View {
    let groups: [LocalMusicGroup]
    let category: LocalMusicCategory
    @Binding var scrollOffset: CGFloat
    @Environment(LocalMusicStore.self) private var store
    @State private var dialog: PisaDialog?
    @State private var notice: PisaMessage?

    var body: some View {
        PisaDetailScroll(onOffsetChange: { scrollOffset = $0 }) {
            if groups.isEmpty {
                ContentUnavailableView("暂无\(category.rawValue)", systemImage: "music.note.list")
                    .padding(.vertical, 32)
            }
            ForEach(groups) { group in
                HStack(spacing: 4) {
                    AppRouteLink(route: .localMusicGroup(group.key)) {
                        HStack(spacing: 12) {
                            LocalMusicGroupArtwork(group: group)
                                .frame(width: 46, height: 46)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(group.key.title)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(PisaTheme.text)
                                    .lineLimit(1)
                                if !group.key.subtitle.isEmpty {
                                    Text(group.key.subtitle)
                                        .font(.caption)
                                        .foregroundStyle(PisaTheme.secondary)
                                        .lineLimit(1)
                                }
                            }
                            Spacer(minLength: 4)
                            Text("\(group.tracks.count) 首")
                                .font(.caption)
                                .foregroundStyle(PisaTheme.secondary)
                        }
                        .frame(minHeight: 58)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("local.group.\(group.key.title)")
                    if category == .folders {
                        Menu {
                            Button {
                                if store.isNative {
                                    Task {
                                        if await store.scan() != nil {
                                            let count = store.groups(for: .folders).first { $0.key == group.key }?.tracks.count ?? 0
                                            notice = .init("刷新完成，共 \(count) 首歌曲", tone: .success)
                                        }
                                    }
                                } else { notice = .init("刷新完成，共 \(group.tracks.count) 首歌曲", tone: .success) }
                            } label: { Label("刷新文件夹", systemImage: "arrow.clockwise") }
                            Button(role: .destructive) {
                                dialog = PisaDialog(title: "移除文件夹", message: "从曲库移除「\(group.key.title)」？原始文件将保留。",
                                                    confirmTitle: "移除", destructive: true) {
                                    store.remove(group.tracks)
                                }
                            } label: { Label("移除文件夹", systemImage: "trash") }
                        } label: {
                            PisaIcon("ellipsis", size: 24)
                                .foregroundStyle(PisaTheme.secondary)
                                .frame(width: 40, height: 44)
                        }
                        .accessibilityLabel("文件夹更多操作")
                    }
                }
                .padding(.horizontal, 16)
            }
        }
        .pisaDialog($dialog)
        .pisaToast($notice, topInset: 4)
    }
}

struct LocalMusicGroupView: View {
    let key: LocalMusicGroupKey
    var onClose: (() -> Void)? = nil
    @Environment(LocalMusicStore.self) private var store
    @State private var state = CollectionDetailState()
    @State private var scrollOffset: CGFloat = 0
    private var chrome: PisaDetailChrome { .scrolling(offset: scrollOffset) }

    var body: some View {
        let group = store.groups(for: key.category).first { $0.key == key }
            ?? LocalMusicGroup(key: key, tracks: [])
        VStack(spacing: 0) {
            HStack(spacing: 12) {
                LocalMusicGroupArtwork(group: group)
                    .frame(width: 46, height: 46)
                VStack(alignment: .leading, spacing: 5) {
                    if !key.subtitle.isEmpty {
                        Text(key.subtitle)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(PisaTheme.text)
                    }
                    Text("共 \(group.tracks.count) 首歌曲")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                Spacer()
            }
            .padding(16)
            .pisaAmbientDetailHeader(chrome: chrome)
            LocalMusicSongs(songs: group.tracks, queueTitle: key.title, source: .platform(.local),
                            state: $state, scrollOffset: $scrollOffset, onRemove: { store.remove($0) }) {
                EmptyView()
            }
        }
        .background(PisaTheme.canvas.ignoresSafeArea())
        .pisaDetailNavigation(title: key.title, chrome: chrome, onClose: onClose, headerOwnsBackdrop: true)
    }
}
