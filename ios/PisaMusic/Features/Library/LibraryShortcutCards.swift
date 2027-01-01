import SwiftUI

/// 收藏概览与常用资产入口。宽窗口左大卡、右双行四卡，紧凑窗口纵向排列。
struct LibraryShortcutCards: View {
    let library: LibraryCatalog
    let favoritePlaylistCount: Int?
    let layout: LibraryDashboardLayout
    let onFavoritePlaylists: () -> Void

    @Environment(AccountLibraryStore.self) private var accountLibrary
    @Environment(AppRouter.self) private var router
    @Environment(PlaybackStore.self) private var playback
    @Environment(LocalMusicStore.self) private var localMusic
    @Environment(ThirdPartyAccountStore.self) private var thirdPartyAccounts
    @Environment(\.openAccountFeature) private var openAccountFeature

    var body: some View {
        if layout.isWide {
            GeometryReader { proxy in
                let available = max(1, proxy.size.width - 14)
                HStack(spacing: 14) {
                    favoriteCard
                        .frame(width: available * 0.45, height: 166)
                    shortcuts
                        .frame(width: available * 0.55, height: 166)
                }
            }
            .frame(height: 166)
        } else {
            VStack(spacing: 10) {
                favoriteCard
                shortcuts
            }
        }
    }

    private var favoriteCard: some View {
        let tracks = accountLibrary.isActive ? accountLibrary.favorites.tracks : library.favorites.tracks
        return VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                Button {
                    router.open(.favorites)
                } label: {
                    HStack(spacing: 12) {
                        FeatureIcon(symbol: "heart.fill", tone: .rose, size: layout.isWide ? 52 : 44)
                        VStack(alignment: .leading, spacing: 6) {
                            HStack(alignment: .firstTextBaseline, spacing: 8) {
                                Text("我的收藏")
                                    .font(.headline.bold())
                                    .foregroundStyle(PisaTheme.text)
                                Text(accountLibrary.isActive && accountLibrary.current == nil ? "—" : "\(tracks.count) 首")
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(FeatureTone.rose.accent)
                            }
                            .fixedSize(horizontal: false, vertical: true)
                            Text(recentFavorite)
                                .font(.caption)
                                .foregroundStyle(PisaTheme.secondary)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 0)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("library.favorites.detail")

                Button {
                    if let track = tracks.first {
                        playback.play(track, queue: tracks, queueTitle: library.favorites.summary.title)
                    }
                } label: {
                    Image(systemName: "play.fill")
                        .font(.system(size: 20, weight: .semibold))
                        .foregroundStyle(.white)
                        .frame(width: 46, height: 46)
                        .background(FeatureTone.rose.iconGradient, in: Circle())
                }
                .buttonStyle(.plain)
                .disabled(tracks.isEmpty)
                .accessibilityLabel("播放我的收藏")
            }

            Spacer(minLength: 0)

            Divider()
                .overlay(FeatureTone.rose.accent.opacity(0.08))

            sourceAccounts
        }
        .padding(16)
        .frame(maxWidth: .infinity, minHeight: 148, maxHeight: layout.isWide ? .infinity : nil, alignment: .leading)
        .background {
            FeatureTone.rose.surface
                .overlay(alignment: .trailing) {
                    PisaIcon("heart.fill", size: 100)
                        .foregroundStyle(FeatureTone.rose.accent.opacity(0.065))
                        .padding(.trailing, 46)
                        .accessibilityHidden(true)
                }
        }
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
        .overlay {
            RoundedRectangle(cornerRadius: 22, style: .continuous)
                .strokeBorder(FeatureTone.rose.accent.opacity(0.13), lineWidth: 1)
                .allowsHitTesting(false)
        }
    }

    private var recentFavorite: String {
        guard let track = (accountLibrary.isActive ? accountLibrary.favorites.tracks : library.favorites.tracks).first else { return "收藏喜欢的歌曲" }
        return "最近喜欢 · \(track.title) - \(track.artist)"
    }

    private var sourceAccounts: some View {
        Group {
            if layout.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) {
                    sourceStatus(.kg, color: .blue)
                    sourceStatus(.wy, color: .red)
                    sourceStatus(.qq, color: .green)
                }
            } else {
                HStack(spacing: 10) {
                    sourceStatus(.kg, color: .blue)
                    Divider().frame(height: 20)
                    sourceStatus(.wy, color: .red)
                    Divider().frame(height: 20)
                    sourceStatus(.qq, color: .green)
                }
            }
        }
    }

    private func sourceStatus(_ provider: ThirdPartyProvider, color: Color) -> some View {
        Button {
            if !accountLibrary.isActive && thirdPartyAccounts.accounts[provider]?.validity == .valid {
                router.open(.thirdPartyFavorites(provider))
            } else {
                openAccountFeature(.thirdPartyAccounts)
            }
        } label: {
            HStack(spacing: 6) {
                Text(provider.rawValue)
                    .font(.caption2.bold())
                    .foregroundStyle(.white)
                    .frame(width: 25, height: 25)
                    .background(color.gradient, in: RoundedRectangle(cornerRadius: 8))
                Text(accountLibrary.isActive ? "待接入" : thirdPartyAccounts.status(for: provider))
                    .font(.caption)
                    .foregroundStyle(PisaTheme.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(provider.title)收藏，\(thirdPartyAccounts.status(for: provider))")
        .accessibilityIdentifier("library.thirdParty.\(provider.rawValue)")
    }

    private var shortcuts: some View {
        let columns = Array(repeating: GridItem(.flexible(), spacing: 10), count: layout.isAccessibilitySize ? 1 : 2)
        return LazyVGrid(columns: columns, spacing: 10) {
            LibraryShortcutCard(title: "歌单收藏", subtitle: favoritePlaylistCount.map { "\($0) 个" } ?? "—", symbol: "music.note.list.star", tone: .amber, action: onFavoritePlaylists)
            LibraryShortcutCard(title: "歌手收藏", subtitle: accountLibrary.isActive ? "待接入" : "0 位", symbol: "person", tone: .violet) {
                router.open(.favoriteArtists)
            }
            LibraryShortcutCard(title: "我的音乐", subtitle: accountLibrary.isActive ? "本地曲库" : "\(localMusic.tracks.count) 首", symbol: "music.note", tone: .sky) {
                router.open(.localMusic)
            }
            LibraryShortcutCard(title: "下载管理", subtitle: accountLibrary.isActive ? "本机下载" : "\(library.downloads.tracks.count) 首", symbol: "arrow.down.circle", tone: .emerald) {
                router.open(.downloads)
            }
        }
    }
}

private struct LibraryShortcutCard: View {
    let title: String
    let subtitle: String
    let symbol: String
    let tone: FeatureTone
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 11) {
                FeatureIcon(symbol: symbol, tone: tone, size: 42)
                VStack(alignment: .leading, spacing: 5) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PisaTheme.text)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .padding(12)
            .frame(maxWidth: .infinity, minHeight: 78, alignment: .leading)
            .background(tone.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
            .overlay {
                RoundedRectangle(cornerRadius: 20, style: .continuous)
                    .strokeBorder(tone.accent.opacity(0.12), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }
}
