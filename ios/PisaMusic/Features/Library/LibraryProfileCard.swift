import SwiftUI

struct LibraryProfileCard: View {
    let profile: LibraryProfile
    let favoriteCount: Int
    let playlistCount: Int

    var body: some View {
        NavigationLink(value: AppRoute.account) {
            VStack(alignment: .leading, spacing: 18) {
                HStack(spacing: 14) {
                    MusicArtworkView(asset: "DefaultTrackCover", cornerRadius: 30)
                        .frame(width: 60, height: 60)
                        .overlay { Circle().strokeBorder(.white.opacity(0.7), lineWidth: 2) }
                    VStack(alignment: .leading, spacing: 6) {
                        Text(profile.name)
                            .font(.title3.weight(.bold))
                        Text(profile.signature)
                            .font(.caption)
                            .foregroundStyle(.white.opacity(0.78))
                    }
                    Spacer()
                    Image(systemName: "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.white.opacity(0.8))
                }

                HStack(spacing: 12) {
                    statistic("收藏曲目", value: "\(favoriteCount)")
                    statistic("我的歌单", value: "\(playlistCount)")
                    statistic("听歌分钟", value: "\(profile.listeningMinutes)")
                }
            }
            .foregroundStyle(.white)
            .padding(18)
            .frame(maxWidth: .infinity)
            .background {
                GeometryReader { proxy in
                    Image("MineHeader")
                        .resizable()
                        .scaledToFill()
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped()
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    private func statistic(_ label: String, value: String) -> some View {
        VStack(spacing: 4) {
            Text(value)
                .font(.title3.weight(.bold).monospacedDigit())
            Text(label)
                .font(.caption2)
                .foregroundStyle(.white.opacity(0.75))
        }
        .frame(maxWidth: .infinity)
    }
}
