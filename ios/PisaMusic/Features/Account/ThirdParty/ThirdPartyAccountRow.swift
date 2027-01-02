import SwiftUI

struct ThirdPartySourceBadge: View {
    let provider: ThirdPartyProvider
    var large = false

    var body: some View {
        TrackSourceBadge(identity: .platform(provider.musicSource), size: large ? 44 : 16)
    }
}

struct ThirdPartyAccountRow: View {
    let provider: ThirdPartyProvider
    let account: ThirdPartyAccount?
    var isChecking = false
    var showsMore = true

    var body: some View {
        HStack(spacing: 12) {
            if let account {
                MusicArtworkView(asset: "AccountAppIcon", cornerRadius: 22, remoteURL: account.avatarURL)
                    .frame(width: 44, height: 44)
            } else {
                ThirdPartySourceBadge(provider: provider, large: true)
            }

            if let account {
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Text(account.nickname).font(.subheadline.weight(.semibold)).lineLimit(1)
                        if account.isVIP == true && account.validity == .valid {
                            Text("VIP")
                                .font(.caption2.bold())
                                .foregroundStyle(FeatureTone.amber.accent)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 2)
                                .background(FeatureTone.amber.accent.opacity(0.10), in: Capsule())
                        }
                        ThirdPartySourceBadge(provider: provider)
                    }
                    Text(account.statusText)
                        .font(.caption)
                        .foregroundStyle(!account.isWebOnly && account.validity == .expired ? FeatureTone.rose.accent : PisaTheme.secondary)
                }
                Spacer(minLength: 4)
                if isChecking {
                    ProgressView()
                } else if showsMore {
                    PisaIcon("ellipsis", size: 23)
                        .foregroundStyle(PisaTheme.secondary)
                }
            } else {
                Text(provider.title).font(.subheadline.weight(.medium))
                Spacer(minLength: 4)
                if isChecking {
                    ProgressView()
                } else {
                    Text("未登录")
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                    PisaIcon("chevron.right", size: 17)
                        .foregroundStyle(PisaTheme.tertiary)
                }
            }
        }
        .foregroundStyle(PisaTheme.text)
        .frame(minHeight: 63)
        .contentShape(Rectangle())
    }
}
