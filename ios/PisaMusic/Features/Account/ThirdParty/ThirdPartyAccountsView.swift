import SwiftUI

struct ThirdPartyAccountsView: View {
    let library: LibraryCatalog
    let isCard: Bool
    @Environment(ThirdPartyAccountStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var action: PendingAction?
    @State private var notice: String?
    @State private var importPresented = false

    private enum PendingAction: Identifiable {
        case signIn(ThirdPartyProvider)
        case clear(ThirdPartyProvider?)

        var id: String {
            switch self {
            case .signIn(let provider): "login-\(provider.rawValue)"
            case .clear(let provider): "clear-\(provider?.rawValue ?? "all")"
            }
        }

        var title: String {
            switch self {
            case .signIn(let provider): "\(provider.title)登录"
            case .clear: "清除登录"
            }
        }

        var message: String {
            switch self {
            case .signIn(let provider): "模拟登录\(provider.title)，无需真实账号或凭据。"
            case .clear(let provider):
                if let provider { "确定清除\(provider.title)的模拟登录信息？" }
                else { "确定清除全部第三方模拟登录信息？" }
            }
        }
    }

    var body: some View {
        @Bindable var store = store

        VStack(spacing: 0) {
            AccountFeatureHeader(title: "三方账号管理", isCard: isCard, onBack: dismiss.callAsFunction) {
                Menu {
                    Button {
                        refresh()
                    } label: {
                        Label("批量刷新", systemImage: "arrow.clockwise")
                    }
                    .disabled(store.accounts.isEmpty)
                    Button(role: .destructive) {
                        action = .clear(nil)
                    } label: {
                        Label("全部清除", systemImage: "trash")
                    }
                    .disabled(store.accounts.isEmpty)
                } label: {
                    PisaIcon("ellipsis", size: 23, weight: .semibold)
                        .frame(width: 44, height: 44)
                        .nativeGlassSurface(in: Circle(), interactive: true, fallbackFill: PisaTheme.canvas)
                }
                .accessibilityLabel("更多操作")
                .accessibilityIdentifier("thirdParty.more")
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    VStack(alignment: .leading, spacing: 9) {
                        Toggle("自动刷新凭据", isOn: $store.autoRefresh)
                            .font(.subheadline.weight(.semibold))
                            .tint(PisaTheme.brand)
                            .accessibilityIdentifier("thirdParty.autoRefresh")
                        Text(verbatim: "按各平台周期自动续期：KG 20~25天、WY 30~170天、QQ 48~68h；KL 请从 KLAUTO 导入")
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                        HStack {
                            Text("上次刷新 \(lastRefreshText)")
                            Spacer(minLength: 6)
                            Text("上次结果：\(store.lastResult)")
                        }
                        .font(.caption2)
                        .foregroundStyle(PisaTheme.secondary)
                    }
                    .padding(14)
                    .background(PisaTheme.mutedSurface.opacity(0.8), in: RoundedRectangle(cornerRadius: 16))

                    if let notice {
                        Text(notice)
                            .font(.footnote)
                            .foregroundStyle(PisaTheme.brand)
                            .accessibilityIdentifier("thirdParty.notice")
                    }

                    VStack(spacing: 0) {
                        ForEach(ThirdPartyProvider.allCases) { provider in
                            accountRow(provider)
                            if provider != ThirdPartyProvider.allCases.last {
                                Divider().padding(.leading, 56)
                            }
                        }
                    }

                    Text("当前为模拟账号管理，凭据和刷新结果仅用于预览。")
                        .font(.caption)
                        .foregroundStyle(PisaTheme.tertiary)
                        .frame(maxWidth: .infinity, alignment: .center)
                }
                .frame(maxWidth: 520)
                .padding(.horizontal, 22)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity)
            }
            .scrollBounceBehavior(.basedOnSize)

            Button {
                importPresented = true
            } label: {
                HStack(spacing: 8) {
                    PisaIcon("square.and.arrow.down", size: 23)
                    Text("导入歌单").font(.headline)
                }
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity, minHeight: 48)
                .background(store.importProviders.isEmpty ? PisaTheme.tertiary : PisaTheme.brand, in: Capsule())
            }
            .buttonStyle(.plain)
            .disabled(store.importProviders.isEmpty)
            .accessibilityIdentifier("thirdParty.import")
            .frame(maxWidth: 520)
            .padding(.horizontal, 22)
            .padding(.vertical, 12)
        }
        .foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
        .alert(item: $action) { pending in
            switch pending {
            case .signIn(let provider):
                Alert(title: Text(pending.title), message: Text(pending.message),
                      primaryButton: .default(Text("模拟登录")) {
                    store.signIn(provider)
                    notice = "\(provider.title)模拟登录成功"
                }, secondaryButton: .cancel(Text("取消")))
            case .clear(let provider):
                Alert(title: Text(pending.title), message: Text(pending.message),
                      primaryButton: .destructive(Text("确认清除")) {
                    store.clear(provider)
                    notice = "已清除\(provider?.title ?? "全部三方账号")模拟登录"
                }, secondaryButton: .cancel(Text("取消")))
            }
        }
        .sheet(isPresented: $importPresented) {
            ThirdPartyPlaylistImportView(library: library) { count in
                notice = "已模拟导入 \(count) 个歌单"
            }
            .presentationSizing(.form)
            .presentationCornerRadius(26)
        }
    }

    private var lastRefreshText: String {
        store.lastRefresh?.formatted(.dateTime.month().day().hour().minute().locale(Locale(identifier: "zh_CN"))) ?? "暂无"
    }

    @ViewBuilder
    private func accountRow(_ provider: ThirdPartyProvider) -> some View {
        if let account = store.accounts[provider] {
            Menu {
                Button {
                    refresh(provider)
                } label: { Label("刷新", systemImage: "arrow.clockwise") }
                Button {
                    action = .signIn(provider)
                } label: { Label("重新登录", systemImage: "person.crop.circle") }
                if provider == .kl {
                    Button("从 KLAUTO 导入") {
                        store.signIn(provider)
                        notice = "已模拟从 KLAUTO 导入账号"
                    }
                }
                Button(role: .destructive) {
                    action = .clear(provider)
                } label: { Label("清除", systemImage: "trash") }
            } label: {
                ThirdPartyAccountRow(provider: provider, account: account)
            }
            .accessibilityIdentifier("thirdParty.account.\(provider.rawValue)")
        } else {
            Button {
                action = .signIn(provider)
            } label: {
                ThirdPartyAccountRow(provider: provider, account: nil)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("thirdParty.account.\(provider.rawValue)")
        }
    }

    private func refresh(_ provider: ThirdPartyProvider? = nil) {
        let result = store.refresh(provider)
        if result.failure == 0 {
            notice = "模拟刷新成功"
        } else {
            notice = "模拟刷新完成，\(result.failure) 个账号过期，请重新登录。"
        }
    }
}
