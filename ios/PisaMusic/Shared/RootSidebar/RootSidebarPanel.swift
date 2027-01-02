import SwiftUI

/// 根据 Android 侧栏使用相同的图标语义、顺序及深浅色着色。
private enum RootSidebarTint {
    case blue, teal, orange, cyan, violet, green

    var color: Color {
        switch self {
        case .blue: PisaTheme.adaptive(0x2196F3, 0x64B5F6)
        case .teal: PisaTheme.adaptive(0x14A68B, 0x4DD6B5)
        case .orange: PisaTheme.adaptive(0xE69A24, 0xFFC46B)
        case .cyan: PisaTheme.adaptive(0x0B9EAC, 0x55D1DF)
        case .violet: PisaTheme.adaptive(0x8B5CF6, 0xB39DFF)
        case .green: PisaTheme.adaptive(0x3DA65A, 0x75D990)
        }
    }
}

private struct RootSidebarEntry: Identifiable {
    let title: String
    let symbol: String
    let tint: RootSidebarTint
    let route: AppRoute
    var usesAvatar = false

    var id: AppRoute { route }

    init(_ title: String, _ symbol: String, _ tint: RootSidebarTint, _ route: AppRoute, usesAvatar: Bool = false) {
        self.title = title
        self.symbol = symbol
        self.tint = tint
        self.route = route
        self.usesAvatar = usesAvatar
    }

    init(_ feature: RootSidebarFeature, tint: RootSidebarTint) {
        self.init(feature.title, feature.symbol, tint, .sidebarFeature(feature))
    }
}

struct RootSidebarPanel: View {
    let profile: LibraryProfile
    let isSignedIn: Bool
    let avatarAsset: String
    let avatarURL: URL?
    let unreadShortcuts: Set<AppRoute>
    let builtinItems: [String: StartupSidebarBuiltin]
    let isMock: Bool
    let onSelect: (AppRoute) -> Void

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private static let shortcuts: [RootSidebarEntry] = [
        .init(.checkUpdate, tint: .orange),
        .init("主题外观", "paintpalette", .teal, .settings),
        .init("个人资料", "person.crop.circle", .blue, .account, usesAvatar: true),
        .init(.linkImport, tint: .teal),
        .init(.feedback, tint: .cyan),
    ]

    private static let features: [RootSidebarEntry] = [
        .init(.recognition, tint: .blue),
        .init(.importPlaylists, tint: .teal),
        .init(.contribution, tint: .orange),
        .init(.klAuto, tint: .orange),
        .init(.contactAuthor, tint: .blue),
        .init("站内通知", "bell", .teal, .notifications),
    ]

    private static let bottomEntries: [RootSidebarEntry] = [
        .init(.scan, tint: .blue),
        .init(.feedback, tint: .cyan),
        .init("设置", "gearshape", .violet, .settings),
        .init("切换本地", "rectangle.stack.fill", .green, .localMusic),
    ]

    private var columns: [GridItem] {
        Array(repeating: GridItem(.flexible(), spacing: 6), count: dynamicTypeSize.isAccessibilitySize ? 2 : 4)
    }

    var body: some View {
        GeometryReader { proxy in
            if dynamicTypeSize.isAccessibilitySize || proxy.size.height < 430 {
                ScrollView {
                    VStack(spacing: 10) {
                        header
                        menuContent
                        footer
                    }
                    .padding(14)
                }
            } else {
                VStack(spacing: 2) {
                    header
                        .padding(.horizontal, 14)
                        .padding(.top, 12)
                        .padding(.bottom, 8)

                    ScrollView {
                        menuContent
                            .padding(.horizontal, 14)
                            .padding(.vertical, 4)
                    }
                    .scrollIndicators(.hidden)
                    .defaultScrollAnchor(.top)

                    footer
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                }
            }
        }
        .foregroundStyle(PisaTheme.text)
        .accessibilityIdentifier("library.sidebar.panel")
    }

    private var header: some View {
        HStack(spacing: 12) {
            Button { onSelect(.account) } label: {
                HStack(spacing: 10) {
                    MusicArtworkView(asset: avatarAsset, cornerRadius: 24, remoteURL: avatarURL)
                        .frame(width: 48, height: 48)
                    Text(isSignedIn ? profile.name : "登录 / 注册")
                        .font(.headline)
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    PisaIcon("chevron.right", size: 18)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(isSignedIn ? "个人账号" : "登录 / 注册")
            .accessibilityIdentifier("account.sidebar.entry")

            Button { onSelect(.sidebarFeature(.scan)) } label: {
                HStack(spacing: 6) {
                    PisaIcon("qrcode.viewfinder", size: 21)
                        .foregroundStyle(RootSidebarTint.blue.color)
                    Text("扫一扫")
                        .font(.subheadline.weight(.medium))
                }
                .padding(.horizontal, 11)
                .frame(minHeight: 40)
                .background(PisaTheme.canvas.opacity(0.8), in: Capsule())
            }
            .buttonStyle(.plain)
            .fixedSize(horizontal: true, vertical: false)
            .accessibilityIdentifier("library.sidebar.scan")
        }
    }

    private var menuContent: some View {
        VStack(spacing: 9) {
            LazyVGrid(columns: columns, alignment: .leading, spacing: 8) {
                ForEach(Self.shortcuts.compactMap(configuredEntry)) { entry in
                    shortcut(entry)
                }
            }

            VStack(spacing: 0) {
                ForEach(Self.features.compactMap(configuredEntry)) { entry in
                    featureRow(entry)
                }
            }
        }
    }

    private func configuredEntry(_ entry: RootSidebarEntry) -> RootSidebarEntry? {
        let key: String
        switch entry.route {
        case .settings: key = "theme"
        case .sidebarFeature(.importPlaylists): key = "import_playlists"
        case .sidebarFeature(.contribution): key = "firefly"
        case .sidebarFeature(.klAuto): key = "kl_auto"
        case .sidebarFeature(.linkImport): key = "link_import"
        default: return entry
        }
        guard let config = builtinItems[key] else { return key == "kl_auto" && !isMock ? nil : entry }
        guard config.enabled else { return nil }
        let name = config.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return .init(name.isEmpty ? entry.title : name, entry.symbol, entry.tint, entry.route, usesAvatar: entry.usesAvatar)
    }

    private func shortcut(_ entry: RootSidebarEntry) -> some View {
        Button { onSelect(entry.route) } label: {
            VStack(spacing: 6) {
                ZStack {
                    Circle()
                        .fill(PisaTheme.canvas.opacity(0.88))
                        .frame(width: 48, height: 48)
                    if entry.usesAvatar {
                        MusicArtworkView(asset: avatarAsset, cornerRadius: 4, remoteURL: avatarURL)
                            .frame(width: 26, height: 26)
                    } else {
                        PisaIcon(entry.symbol, size: 25)
                            .foregroundStyle(entry.tint.color)
                    }
                }
                HStack(spacing: 4) {
                    if unreadShortcuts.contains(entry.route) {
                        Circle()
                            .fill(.red)
                            .frame(width: 6, height: 6)
                    }
                    Text(entry.title)
                        .font(.caption)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 5)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(entry.title)
        .accessibilityValue(unreadShortcuts.contains(entry.route) ? "有新内容" : "")
    }

    private func featureRow(_ entry: RootSidebarEntry) -> some View {
        Button { onSelect(entry.route) } label: {
            HStack(spacing: 13) {
                PisaIcon(entry.symbol, size: 23)
                    .foregroundStyle(entry.tint.color)
                Text(entry.title)
                    .font(.subheadline)
                if unreadShortcuts.contains(entry.route) {
                    Circle().fill(.red).frame(width: 6, height: 6)
                }
                Spacer(minLength: 4)
                if entry.route == .sidebarFeature(.importPlaylists) {
                    sourceTags
                }
                PisaIcon("chevron.right", size: 16)
                    .foregroundStyle(PisaTheme.secondary)
            }
            .padding(.horizontal, 3)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(entry.title)
        .accessibilityIdentifier("library.sidebar.feature.\(entry.symbol)")
    }

    private var sourceTags: some View {
        HStack(spacing: 4) {
            ForEach([MusicSource.kg, .wy, .local, .qq], id: \.self) { source in
                TrackSourceBadge(identity: .platform(source))
            }
        }
        .accessibilityHidden(true)
    }

    private var footer: some View {
        LazyVGrid(columns: columns, spacing: 8) {
            ForEach(Self.bottomEntries) { entry in
                Button { onSelect(entry.route) } label: {
                    VStack(spacing: 6) {
                        PisaIcon(entry.symbol, size: 23)
                            .foregroundStyle(entry.tint.color)
                        Text(entry.title)
                            .font(.caption)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity, minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(entry.title)
                .accessibilityIdentifier("library.sidebar.footer.\(entry.symbol)")
            }
        }
    }
}
