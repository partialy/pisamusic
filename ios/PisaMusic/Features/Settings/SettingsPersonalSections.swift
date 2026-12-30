import SwiftUI
import UIKit

struct SettingsPersonalSections: View {
    let category: SettingsCategory
    let profile: LibraryProfile

    @Environment(PlaybackStore.self) private var playback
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
        Section("个人资料") {
            HStack(spacing: 14) {
                MusicArtworkView(asset: "DefaultTrackCover", cornerRadius: 28)
                    .frame(width: 56, height: 56)
                VStack(alignment: .leading, spacing: 5) {
                    Text(profile.name).font(.headline)
                    Text(profile.signature)
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                }
            }
            LabeledContent("等级", value: "Lv \(profile.level)")
            LabeledContent("累计听歌", value: "\(profile.listeningMinutes) 分钟")
        }
        Section("账号与安全") {
            SettingsUnavailableRow(title: "账号安全")
            SettingsUnavailableRow(title: "第三方账号")
            LabeledContent("KG 账号", value: "未登录")
            LabeledContent("WY 账号", value: "未登录")
            LabeledContent("QQ 账号", value: "未登录")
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

    private func flow(_ keyPath: WritableKeyPath<FlowBackgroundConfig, Double>) -> Binding<Double> {
        Binding(get: { playback.flowBackgroundConfig[keyPath: keyPath] }, set: { value in
            var config = playback.flowBackgroundConfig
            config[keyPath: keyPath] = value
            playback.updateFlowBackgroundConfig(config)
        })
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
            SettingsSliderRow(title: "光晕强度", valueText: "\(Int(playback.flowBackgroundConfig.glowIntensity * 100))%", value: flow(\.glowIntensity), range: 0.1...1)
            SettingsSliderRow(title: "流动幅度", valueText: "\(Int(playback.flowBackgroundConfig.motionAmplitude * 100))%", value: flow(\.motionAmplitude), range: 0...1)
            SettingsSliderRow(title: "流动速度", valueText: String(format: "%.1fx", playback.flowBackgroundConfig.speedMultiplier), value: flow(\.speedMultiplier), range: 0.2...2, step: 0.1)
            Button("恢复默认") { playback.updateFlowBackgroundConfig(FlowBackgroundConfig()) }
        }
    }
}
