import SwiftUI

struct LibraryProfileCard: View {
    let profile: LibraryProfile
    let favoriteCount: Int
    let playlistCount: Int
    let localCount: Int
    let layout: LibraryDashboardLayout

    var body: some View {
        Group {
            if layout.isWide {
                HStack(spacing: 24) {
                    identity
                    Spacer(minLength: 20)
                    statistics
                        .frame(maxWidth: 380)
                }
            } else {
                VStack(alignment: .leading, spacing: 16) {
                    identity
                    statistics
                }
            }
        }
        .padding(.vertical, 8)
    }

    private var identity: some View {
        NavigationLink(value: AppRoute.account) {
            HStack(spacing: 16) {
                MusicArtworkView(asset: "DefaultTrackCover", cornerRadius: 48)
                    .frame(width: layout.isWide ? 78 : 62, height: layout.isWide ? 78 : 62)
                    .overlay { Circle().strokeBorder(PisaTheme.brand.opacity(0.22), lineWidth: 3) }

                VStack(alignment: .leading, spacing: 8) {
                    Text(profile.name)
                        .font(.title2.bold())
                        .foregroundStyle(PisaTheme.text)
                        .lineLimit(1)
                    Text("Lv \(profile.level) · 累计听歌 \(profile.listeningMinutes) 分钟")
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var statistics: some View {
        HStack(spacing: 8) {
            statistic("收藏曲目", value: favoriteCount)
            divider
            statistic("自建与收藏歌单", value: playlistCount)
            divider
            statistic("本地与已下载", value: localCount)
        }
    }

    private var divider: some View {
        Rectangle()
            .fill(PisaTheme.tertiary.opacity(0.24))
            .frame(width: 1, height: 30)
            .accessibilityHidden(true)
    }

    private func statistic(_ label: String, value: Int) -> some View {
        VStack(spacing: 5) {
            Text(value.formatted())
                .font(.title2.weight(.bold).monospacedDigit())
                .foregroundStyle(PisaTheme.text)
            Text(label)
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .combine)
    }
}
