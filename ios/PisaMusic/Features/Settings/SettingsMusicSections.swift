import SwiftUI

struct SettingsMusicSections: View {
    let category: SettingsCategory
    @Environment(PlaybackStore.self) private var playback
    @StoredPreference(PreferenceKeys.keepScreenOn) private var keepScreenOn
    @StoredPreference(PreferenceKeys.autoNextNoSource) private var autoNextNoSource
    @StoredPreference(PreferenceKeys.downloadQuality) private var downloadQuality
    @StoredPreference(PreferenceKeys.downloadLyrics) private var downloadLyrics
    @StoredPreference(PreferenceKeys.writeCover) private var writeCover
    @StoredPreference(PreferenceKeys.writeTags) private var writeTags
    @StoredPreference(PreferenceKeys.writeLyrics) private var writeLyrics
    private var lyricPreferences = PlayerLyricPreferences()

    init(category: SettingsCategory) {
        self.category = category
    }

    var body: some View {
        switch category {
        case .playback: playbackSections
        case .audio: audioSections
        case .lyrics: lyricsSections
        case .download: downloadSections
        default: EmptyView()
        }
    }

    @ViewBuilder
    private var playbackSections: some View {
        Section("音乐播放") {
            SettingsNavigationRow(title: "默认播放音质", value: playback.selectedQuality.title, destination: .playbackQuality)
            Button {
                playback.togglePlayMode()
            } label: {
                LabeledContent("播放模式", value: playback.playMode.title)
            }
            SettingsNavigationRow(
                title: "定时关闭",
                value: playback.sleepTimerMinutes.map { "\($0) 分钟" } ?? "关闭",
                destination: .sleepTimer
            )
        }
        Section {
            Toggle("保持屏幕常亮", isOn: $keepScreenOn)
            Toggle("无源自动下一曲", isOn: $autoNextNoSource)
            SettingsUnavailableRow(title: "自动换源策略")
        } header: {
            Text("播放行为")
        } footer: {
            Text("播放行为配置为本地模拟，音源和设备控制待接入。")
        }
    }

    @ViewBuilder
    private var audioSections: some View {
        Section("基础调音") {
            SettingsNavigationRow(title: "倍速与升降调", value: playback.tuning.badgeText ?? "默认", destination: .audioTuning)
        }
        Section("高级音效") {
            SettingsUnavailableRow(title: "音效预设")
            SettingsUnavailableRow(title: "参数均衡器")
            SettingsUnavailableRow(title: "音色增强")
            SettingsUnavailableRow(title: "空间音效")
            SettingsUnavailableRow(title: "环境混响")
            SettingsUnavailableRow(title: "输出与保护")
        }
    }

    private var lyricsSections: some View {
        Section("播放页歌词") {
            SettingsNavigationRow(title: "歌词样式与排版", value: lyricPreferences.style.title, destination: .lyricEditor)
            LabeledContent("字号", value: "\(Int(lyricPreferences.fontSize)) pt")
            LabeledContent("对齐方式", value: lyricPreferences.alignment.title)
        }
    }

    @ViewBuilder
    private var downloadSections: some View {
        Section("下载配置") {
            LabeledContent("下载目录", value: "文件 App / Pisa Music / 下载")
            SettingsNavigationRow(title: "默认下载音质", value: downloadQuality.title, destination: .downloadQuality)
            SettingsUnavailableRow(title: "文件命名规则")
        }
        Section {
            Toggle("同时下载歌词", isOn: $downloadLyrics)
            Toggle("写入音频封面", isOn: $writeCover)
            Toggle("写入音频标签", isOn: $writeTags)
            Toggle("写入内嵌歌词", isOn: $writeLyrics)
        } header: {
            Text("文件与元数据")
        } footer: {
            Text("默认下载音质与同时下载歌词已接入；音频标签、内嵌封面与内嵌歌词写入将在后续版本接入。")
        }
    }
}
