import SwiftUI

struct ContactAvatar: View {
    let asset: String?
    let symbol: String
    let size: CGFloat
    var online = false

    var body: some View {
        ZStack(alignment: .bottomTrailing) {
            if let asset {
                Image(asset)
                    .resizable()
                    .scaledToFill()
                    .frame(width: size, height: size)
                    .clipShape(Circle())
            } else {
                Circle()
                    .fill(FeatureTone.sky.surface)
                    .overlay { PisaIcon(symbol, size: size * 0.50).foregroundStyle(PisaTheme.brand) }
                    .frame(width: size, height: size)
            }
            if online {
                Circle()
                    .fill(Color.green)
                    .frame(width: 10, height: 10)
                    .overlay { Circle().strokeBorder(PisaTheme.canvas, lineWidth: 2) }
            }
        }
        .accessibilityHidden(true)
    }
}

struct ContactOfficialBadge: View {
    var body: some View {
        Text("官方")
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(FeatureTone.sky.accent)
            .padding(.horizontal, 5)
            .padding(.vertical, 3)
            .background(PisaTheme.brand.opacity(0.10), in: RoundedRectangle(cornerRadius: 4))
            .fixedSize()
    }
}

struct ContactConversationRow: View {
    let conversation: ContactConversation
    let isSelected: Bool

    var body: some View {
        HStack(spacing: 11) {
            ContactAvatar(asset: conversation.avatarAsset, symbol: conversation.symbol, size: 48, online: conversation.isOnline)
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 5) {
                    Text(conversation.title)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                        .layoutPriority(1)
                    if conversation.isOfficial { ContactOfficialBadge() }
                    if conversation.isPinned {
                        PisaIcon("pin", size: 14)
                            .foregroundStyle(PisaTheme.brand)
                            .accessibilityLabel("已置顶")
                    }
                    Spacer(minLength: 0)
                    if let date = conversation.lastMessage?.date {
                        Text(ContactTime.listLabel(date))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(PisaTheme.tertiary)
                            .lineLimit(1)
                    }
                }

                HStack(spacing: 8) {
                    Text(conversation.preview)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    if conversation.unreadCount > 0 {
                        Text(conversation.unreadCount > 99 ? "99+" : String(conversation.unreadCount))
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .frame(minWidth: 19, minHeight: 19)
                            .background(Color.red, in: Capsule())
                            .accessibilityLabel("\(conversation.unreadCount) 条未读")
                    }
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(minHeight: 74)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(isSelected ? PisaTheme.brand.opacity(0.14) : conversation.isPinned ? PisaTheme.brand.opacity(0.055) : .clear)
        .contentShape(Rectangle())
    }
}

enum ContactTime {
    static func listLabel(_ date: Date) -> String {
        if Calendar.current.isDateInToday(date) {
            return date.formatted(.dateTime.hour().minute())
        }
        if Calendar.current.isDateInYesterday(date) { return "昨天" }
        return date.formatted(.dateTime.month().day())
    }

    static func chatLabel(_ date: Date) -> String {
        if Calendar.current.isDateInToday(date) {
            return date.formatted(.dateTime.hour().minute())
        }
        return date.formatted(.dateTime.month().day().hour().minute())
    }
}
