import SwiftUI

struct ThirdPartyAccountsView: View {
    let library: LibraryCatalog
    let isCard: Bool
    @Environment(ThirdPartyAccountStore.self) private var store
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    @State private var loginRequest: ThirdPartyLoginRequest?
    @State private var webLoginSpec: WebMusicLoginSpec?
    @State private var dialog: PisaDialog?
    @State private var notice: PisaMessage?
    @State private var importPresented = false

    var body: some View {
        @Bindable var store = store

        VStack(spacing: 0) {
            PisaModalHeader(title: "三方账号管理", showsClose: isCard, titleIdentifier: "accountFeature.title", backIdentifier: "accountFeature.back", onBack: dismiss.callAsFunction) {
                Menu {
                    Button {
                        Task { await refresh() }
                    } label: {
                        Label("批量刷新", systemImage: "arrow.clockwise")
                    }
                    .disabled((store.accounts.isEmpty && store.lastError == nil) || store.isRefreshing)
                    Button(role: .destructive) {
                        confirmClear()
                    } label: {
                        Label("全部清除", systemImage: "trash")
                    }
                    .disabled((store.accounts.isEmpty && store.lastError == nil) || store.isRefreshing)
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
                            .disabled(store.isRefreshing)
                            .accessibilityIdentifier("thirdParty.autoRefresh")
                        Text(verbatim: "按各平台周期自动续期：KG 20~25天、WY 30~170天、QQ 48~68h；KL 不参与自动续期")
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                        HStack {
                            Text("上次刷新 \(lastRefreshText)")
                            Spacer(minLength: 6)
                            Text("上次结果：\(store.isRefreshing ? "刷新中…" : store.lastResult)")
                        }
                        .font(.caption2)
                        .foregroundStyle(PisaTheme.secondary)
                    }
                    .padding(14)
                    .background(PisaTheme.mutedSurface.opacity(0.8), in: RoundedRectangle(cornerRadius: 16))

                    if store.isLoading {
                        ProgressView("正在读取登录凭据")
                            .frame(maxWidth: .infinity)
                    }
                    VStack(spacing: 0) {
                        ForEach(ThirdPartyProvider.allCases) { provider in
                            accountRow(provider)
                            if provider != ThirdPartyProvider.allCases.last {
                                Divider().padding(.leading, 56)
                            }
                        }
                    }

                    Text(store.isMock ? "当前为模拟账号管理，凭据和刷新结果仅用于预览。" : "凭据仅加密保存在本机钥匙串，不与 Pisa 账号混用。")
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

            PisaActionButton(title: "导入歌单", symbol: "square.and.arrow.down") {
                if store.isMock {
                    importPresented = true
                } else {
                    notice = .init("三方歌单导入将在后续版本接入", tone: .info)
                }
            }
            .disabled(store.importProviders.isEmpty)
            .accessibilityIdentifier("thirdParty.import")
            .frame(maxWidth: 520)
            .padding(.horizontal, 22)
            .padding(.vertical, 12)
        }
        .foregroundStyle(PisaTheme.text)
        .background(PisaTheme.canvas.ignoresSafeArea())
        .pisaDialog($dialog)
        .pisaToast($notice, identifier: "thirdParty.notice")
        .task(id: scenePhase) {
            guard scenePhase == .active else { return }
            await store.validateOnAppear()
            guard !Task.isCancelled else { return }
            if let error = store.lastError {
                notice = .init(error, tone: .warning)
            }
        }
        .sheet(item: $loginRequest) { request in
            PisaModal(size: .compact, phoneDetents: [.height(540), .large]) {
                ThirdPartyLoginView(request: request) {
                    notice = .init("\(request.provider.title)登录成功", tone: .success)
                }
            }
        }
        .sheet(item: Binding(
            get: { webLoginSpec.map { WebSpecBox(spec: $0) } },
            set: { webLoginSpec = $0?.spec }
        )) { box in
            ThirdPartyWebLoginSheet(spec: box.spec) {
                notice = .init("\(box.spec.provider.title)凭据已保存", tone: .success)
            }
        }
        .sheet(isPresented: $importPresented) {
            PisaModal {
                ThirdPartyPlaylistImportView(library: library) { count in
                    notice = .init("已模拟导入 \(count) 个歌单", tone: .success)
                }
            }
        }
    }

    private struct WebSpecBox: Identifiable {
        let spec: WebMusicLoginSpec
        var id: ThirdPartyProvider { spec.provider }
    }

    private var lastRefreshText: String {
        store.lastRefresh?.formatted(.dateTime.month().day().hour().minute().locale(Locale(identifier: "zh_CN"))) ?? "暂无"
    }

    @ViewBuilder
    private func accountRow(_ provider: ThirdPartyProvider) -> some View {
        let checking = store.checkingProviders.contains(provider)
        if let account = store.accounts[provider] {
            if !account.isWebOnly && account.validity == .expired {
                HStack(spacing: 0) {
                    Button { openLogin(provider) } label: {
                        ThirdPartyAccountRow(provider: provider, account: account, isChecking: checking, showsMore: false)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("thirdParty.account.\(provider.rawValue)")

                    Menu {
                        accountActions(provider)
                    } label: {
                        PisaIcon("ellipsis", size: 23)
                            .foregroundStyle(PisaTheme.secondary)
                            .frame(width: 44, height: 44)
                            .contentShape(Rectangle())
                    }
                    .accessibilityLabel("更多账号操作")
                    .accessibilityIdentifier("thirdParty.account.more.\(provider.rawValue)")
                }
            } else {
                Menu {
                    accountActions(provider)
                } label: {
                    ThirdPartyAccountRow(provider: provider, account: account, isChecking: checking)
                }
                .accessibilityIdentifier("thirdParty.account.\(provider.rawValue)")
            }
        } else {
            Button { openLogin(provider) } label: {
                ThirdPartyAccountRow(provider: provider, account: nil, isChecking: checking)
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("thirdParty.account.\(provider.rawValue)")
        }
    }

    @ViewBuilder
    private func accountActions(_ provider: ThirdPartyProvider) -> some View {
        if provider.isCorePlatform {
            Button { Task { await refresh(provider) } } label: { Label("刷新", systemImage: "arrow.clockwise") }
                .disabled(store.isRefreshing || store.checkingProviders.contains(provider))
        }
        Button { openLogin(provider) } label: { Label("重新登录", systemImage: "person.crop.circle") }
        Button(role: .destructive) { confirmClear(provider) } label: {
            Label("清除", systemImage: "trash")
        }
    }

    private func openLogin(_ provider: ThirdPartyProvider) {
        if provider.isWebOnlyPlatform, !store.isMock, let spec = WebMusicLoginSpec.spec(for: provider) {
            webLoginSpec = spec
            return
        }
        loginRequest = ThirdPartyLoginRequest(provider: provider)
    }

    private func confirmClear(_ provider: ThirdPartyProvider? = nil) {
        let name = provider?.title ?? "全部三方账号"
        dialog = PisaDialog(
            title: "清除登录",
            message: "确定清除\(name)的登录信息？",
            confirmTitle: "确认清除",
            destructive: true
        ) {
            Task {
                do {
                    try await store.clear(provider)
                    notice = .init("已清除\(name)登录信息", tone: .success)
                } catch is CancellationError {
                    return
                } catch {
                    notice = .init(error.localizedDescription, tone: .error)
                }
            }
        }
    }

    private func refresh(_ provider: ThirdPartyProvider? = nil) async {
        let result = await store.refresh(provider)
        if !result.failedProviders.isEmpty {
            let names = result.failedProviders.map(\.title).joined(separator: "、")
            notice = .init("刷新失败：\(names)", tone: .warning)
        } else if result.expired == 0 && result.success > 0 {
            notice = .init("刷新成功", tone: .success)
        } else if result.expired > 0 {
            notice = .init("刷新完成，\(result.expired) 个账号过期，请重新登录。", tone: .warning)
        } else {
            notice = .init("暂无可刷新的账号", tone: .info)
        }
    }
}
