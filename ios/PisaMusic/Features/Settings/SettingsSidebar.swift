import SwiftUI

struct SettingsSidebar: View {
    @Binding var query: String
    let selection: SettingsCategory?
    let onSelect: (SettingsCategory) -> Void
    let onExit: () -> Void

    @Environment(\.dockScrollMargin) private var dockScrollMargin
    @Environment(AccountSessionStore.self) private var session
    @Environment(\.openAccount) private var openAccount
    @FocusState private var searchFocused: Bool

    private var searchTerm: String { query.trimmingCharacters(in: .whitespacesAndNewlines) }

    private var matches: [SettingsCategory] {
        SettingsCategory.allCases.filter { $0.matches(searchTerm) }
    }

    var body: some View {
        VStack(spacing: 0) {
            SettingsPaneHeader(
                title: "Pisa Music",
                titleIdentifier: "settings.brand",
                backIdentifier: "settings.exit",
                backLabel: "退出设置",
                onBack: onExit
            )
            search
                .padding(.horizontal, 14)
                .padding(.top, 4)
                .padding(.bottom, 8)

            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if searchTerm.isEmpty {
                        account
                        ForEach(SettingsGroup.allCases) { group in
                            groupView(group)
                        }
                    } else if matches.isEmpty {
                        ContentUnavailableView.search(text: searchTerm)
                            .padding(.vertical, 18)
                    } else {
                        VStack(spacing: 0) {
                            ForEach(matches) { category in
                                row(category)
                            }
                        }
                    }
                }
                .padding(.horizontal, 10)
                .padding(.top, 4)
                .padding(.bottom, 12)
            }
            .scrollDismissesKeyboard(.interactively)
            .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
            .scrollEdgeEffectStyle(.soft, for: .bottom)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private var search: some View {
        HStack(spacing: 8) {
            PisaIcon("magnifyingglass", size: 19)
                .foregroundStyle(PisaTheme.secondary)
            TextField("搜索设置项", text: $query)
                .font(.subheadline)
                .textFieldStyle(.plain)
                .focused($searchFocused)
                .submitLabel(.search)
                .accessibilityIdentifier("settings.search")
                .onSubmit { searchFocused = false }
            if !query.isEmpty {
                Button { query = "" } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(PisaTheme.tertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("清除搜索")
            }
        }
        .padding(.horizontal, 12)
        .frame(minHeight: 40)
        .background(PisaTheme.canvas.opacity(0.88), in: Capsule())
        .overlay {
            Capsule().strokeBorder(PisaTheme.tertiary.opacity(0.18), lineWidth: 1)
                .allowsHitTesting(false)
        }
    }

    private var account: some View {
        Button {
            if session.isSignedIn { select(.account) } else { openAccount() }
        } label: {
            HStack(spacing: 12) {
                MusicArtworkView(asset: session.isSignedIn ? "DefaultTrackCover" : "AccountAppIcon", cornerRadius: 24)
                    .frame(width: 48, height: 48)
                VStack(alignment: .leading, spacing: 4) {
                    Text(session.isSignedIn ? session.profile.name : "登录 / 注册")
                        .font(.headline)
                    Text(session.isSignedIn ? "个人账号 · Lv \(session.profile.level)" : "登录后同步音乐")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                }
                Spacer(minLength: 4)
                PisaIcon("chevron.right", size: 16)
                    .foregroundStyle(PisaTheme.tertiary)
            }
            .padding(10)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(selection == .account ? PisaTheme.brand.opacity(0.12) : PisaTheme.canvas.opacity(0.5), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("settings.category.account")
        .accessibilityAddTraits(selection == .account ? .isSelected : [])
    }

    private func groupView(_ group: SettingsGroup) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(group.rawValue)
                .font(.caption.weight(.semibold))
                .foregroundStyle(PisaTheme.secondary)
                .padding(.leading, 12)
            VStack(spacing: 0) {
                ForEach(group.categories) { category in
                    row(category)
                    if category != group.categories.last {
                        Divider().padding(.leading, 44)
                    }
                }
            }
        }
    }

    private func row(_ category: SettingsCategory) -> some View {
        Button { select(category) } label: {
            HStack(spacing: 12) {
                PisaIcon(category.symbol, size: 23)
                    .foregroundStyle(category.tint)
                Text(category.title)
                    .font(.subheadline.weight(selection == category ? .semibold : .regular))
                    .foregroundStyle(selection == category ? PisaTheme.brand : PisaTheme.text)
                Spacer(minLength: 4)
                PisaIcon("chevron.right", size: 15)
                    .foregroundStyle(selection == category ? PisaTheme.brand : PisaTheme.tertiary)
            }
            .padding(.horizontal, 12)
            .frame(minHeight: 45)
            .background(selection == category ? PisaTheme.brand.opacity(0.12) : .clear, in: RoundedRectangle(cornerRadius: 11))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("settings.category.\(category.rawValue)")
        .accessibilityAddTraits(selection == category ? .isSelected : [])
    }

    private func select(_ category: SettingsCategory) {
        searchFocused = false
        onSelect(category)
    }
}
