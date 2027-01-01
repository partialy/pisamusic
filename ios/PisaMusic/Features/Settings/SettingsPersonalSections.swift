import SwiftUI
import UIKit

struct SettingsPersonalSections: View {
    let category: SettingsCategory
    @Environment(AccountSessionStore.self) private var session
    @Environment(\.openAccount) private var openAccount
    @Environment(\.openAccountFeature) private var openAccountFeature
    @Environment(ThirdPartyAccountStore.self) private var thirdPartyAccounts

    @State private var logoutDialog: PisaDialog?

    @AppStorage(AppAppearance.storageKey) private var appearance: AppAppearance = .system
    @AppStorage(PhoneLayoutPreview.storageKey) private var phonePreviewEnabled = false

    var body: some View {
        switch category {
        case .account: accountSections
        case .appearance: appearanceSections
        case .player: playerSections
        default: EmptyView()
        }
    }

    @ViewBuilder
    private var accountSections: some View {
        if session.isSignedIn {
            Section("个人资料") {
                HStack(spacing: 14) {
                    MusicArtworkView(asset: session.avatarAsset, cornerRadius: 28, remoteURL: session.avatarURL)
                        .frame(width: 56, height: 56)
                    VStack(alignment: .leading, spacing: 5) {
                        Text(session.profile.name).font(.headline)
                        Text(session.profile.signature)
                            .font(.subheadline)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                }
                LabeledContent("等级", value: session.hasRealSession ? (session.listeningSummary.map { "Lv \($0.level.level)" } ?? "待同步") : "Lv \(session.profile.level)")
                LabeledContent("累计听歌", value: session.hasRealSession ? (session.listeningSummary.map { "\($0.totalMinutes) 分钟" } ?? "待同步") : "\(session.profile.listeningMinutes) 分钟")
                Button("编辑个人资料", action: openAccount)
            }
        } else {
            Section("个人账号") {
                Button("登录 / 注册", action: openAccount)
            }
        }
        Section("账号与安全") {
            SettingsUnavailableRow(title: "账号安全")
            Button { openAccountFeature(.thirdPartyAccounts) } label: {
                LabeledContent("第三方账号") {
                    PisaIcon("chevron.right", size: 16)
                        .foregroundStyle(PisaTheme.secondary)
                }
            }
            .accessibilityIdentifier("settings.thirdParty")
            LabeledContent("KG 账号", value: thirdPartyAccounts.status(for: .kg))
            LabeledContent("WY 账号", value: thirdPartyAccounts.status(for: .wy))
            LabeledContent("QQ 账号", value: thirdPartyAccounts.status(for: .qq))
        }
        if session.isSignedIn {
            Section {
                Button("退出登录", role: .destructive) {
                    logoutDialog = PisaDialog(
                        title: "退出登录",
                        message: "确认退出当前账号？",
                        confirmTitle: "退出登录",
                        destructive: true,
                        onConfirm: { session.signOut() }
                    )
                }
                .pisaDialog($logoutDialog)
            }
        }
    }

    @ViewBuilder
    private var appearanceSections: some View {
        Section("主题外观") {
            VStack(alignment: .leading, spacing: 12) {
                Text("颜色模式")
                Picker("颜色模式", selection: $appearance) {
                    ForEach(AppAppearance.allCases) { item in
                        Text(item.title).tag(item)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier("settings.appearance.mode")
            }
            .padding(.vertical, 4)
        }
        Section("界面材质") {
            LabeledContent("顶部导航", value: "系统液态玻璃")
            LabeledContent("底部迷你播放器", value: "系统液态玻璃")
        }
        if UIDevice.current.userInterfaceIdiom == .pad {
            Section {
                Toggle("iPhone 布局预览", isOn: $phonePreviewEnabled)
                    .accessibilityIdentifier("settings.appearance.phonePreview")
            } header: {
                Text("布局预览")
            } footer: {
                Text("在 390 × 844 pt 的视口中体验 iPhone 紧凑布局。")
            }
        }
    }

    @ViewBuilder
    private var playerSections: some View {
        Section("播放器外观") {
            LabeledContent("播放页主题", value: "原生流光主题")
            LabeledContent("迷你播放器底盘", value: "系统液态玻璃")
            LabeledContent("iPad 播放页转场", value: "整页滑动")
            LabeledContent("iPhone 播放页转场", value: "弹性形变")
        }
        Section("流光背景") {
            SettingsNavigationRow(title: "流光背景", value: "调节参数", destination: .flowBackground)
        }
    }
}
