import SwiftUI

/// 对齐 Android 音源标签的昼夜配色。
struct ThirdPartySourceBadge: View {
    let provider: ThirdPartyProvider
    var large = false

    private var palette: (text: Color, fill: Color, border: Color) {
        let values: (UInt32, UInt32, UInt32, UInt32, UInt32, UInt32) = switch provider {
        case .kg: (0x409EFF, 0x79BBFF, 0xECF5FF, 0x1A2F4A, 0x409EFF, 0x66B1FF)
        case .wy: (0xF56C6C, 0xFAB6B6, 0xFEF0F0, 0x3A2424, 0xF56C6C, 0xF89898)
        case .kl: (0x9333EA, 0xD8B4FE, 0xF5ECFF, 0x2E1E44, 0xA855F7, 0xC084FC)
        case .qq: (0x2E713C, 0xACE2AF, 0xEAF7E9, 0x233C2A, 0x78BB82, 0x81C48C)
        case .migu: (0x9C3D49, 0xFFC0C8, 0xFCECEE, 0x43292E, 0xDA868C, 0xDF909A)
        case .fivesing: (0x69498E, 0xE1CCFF, 0xF4ECFA, 0x392B4C, 0xAC92CB, 0xC5A5EB)
        case .qianqian: (0x295D9C, 0xB8DAFF, 0xEAF2FD, 0x263A51, 0x749CCE, 0x8AB8F0)
        }
        return (PisaTheme.adaptive(values.0, values.1), PisaTheme.adaptive(values.2, values.3), PisaTheme.adaptive(values.4, values.5))
    }

    var body: some View {
        Text(provider.rawValue)
            .font(large ? .subheadline.weight(.bold) : .caption2.weight(.semibold))
            .foregroundStyle(palette.text)
            .frame(width: large ? 44 : 30, height: large ? 44 : 19)
            .background(palette.fill, in: RoundedRectangle(cornerRadius: large ? 14 : 5))
            .overlay {
                RoundedRectangle(cornerRadius: large ? 14 : 5)
                    .strokeBorder(palette.border.opacity(0.55), lineWidth: 1)
                    .allowsHitTesting(false)
            }
    }
}

struct ThirdPartyAccountRow: View {
    let provider: ThirdPartyProvider
    let account: ThirdPartyAccount?
    var showsMore = true

    var body: some View {
        HStack(spacing: 12) {
            if account != nil {
                MusicArtworkView(asset: "AccountAppIcon", cornerRadius: 22)
                    .frame(width: 44, height: 44)
            } else {
                ThirdPartySourceBadge(provider: provider, large: true)
            }

            if let account {
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Text(account.nickname).font(.subheadline.weight(.semibold)).lineLimit(1)
                        if account.isVIP && account.validity == .valid {
                            Text("VIP")
                                .font(.caption2.bold())
                                .foregroundStyle(FeatureTone.amber.accent)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 2)
                                .background(FeatureTone.amber.accent.opacity(0.10), in: Capsule())
                        }
                        ThirdPartySourceBadge(provider: provider)
                    }
                    Text(account.validity.rawValue)
                        .font(.caption)
                        .foregroundStyle(account.validity == .expired ? FeatureTone.rose.accent : PisaTheme.secondary)
                }
                Spacer(minLength: 4)
                if showsMore {
                    PisaIcon("ellipsis", size: 23)
                        .foregroundStyle(PisaTheme.secondary)
                }
            } else {
                Text(provider.title).font(.subheadline.weight(.medium))
                Spacer(minLength: 4)
                Text("未登录")
                    .font(.subheadline)
                    .foregroundStyle(PisaTheme.secondary)
                PisaIcon("chevron.right", size: 17)
                    .foregroundStyle(PisaTheme.tertiary)
            }
        }
        .foregroundStyle(PisaTheme.text)
        .frame(minHeight: 63)
        .contentShape(Rectangle())
    }
}
