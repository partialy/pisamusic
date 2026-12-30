import SwiftUI

struct SettingsMusicSections: View {
    let category: SettingsCategory
    @Environment(PlaybackStore.self) private var playback
    @AppStorage("pisa.settings.playback.keepScreenOn") private var keepScreenOn = false
    @AppStorage("pisa.settings.playback.autoNextNoSource") private var autoNextNoSource = true
    @AppStorage("pisa.settings.download.quality") private var downloadQuality = AudioQualityOption.lossless
    @AppStorage("pisa.settings.download.lyrics") private var downloadLyrics = true
    @AppStorage("pisa.settings.download.cover") private var writeCover = true
    @AppStorage("pisa.settings.download.tags") private var writeTags = true
    @AppStorage("pisa.settings.download.embeddedLyrics") private var writeLyrics = false

    var body: some View {
        switch category {
        case .playback: playbackSections
        case .audio: audioSections
        case .lyrics: PlayerLyricSettingsContent(usesDarkPreview: true)
        case .download: downloadSections
        default: EmptyView()
        }
    }

    private var quality: Binding<AudioQualityOption> {
        Binding(get: { playback.selectedQuality }, set: { playback.selectQuality($0) })
    }

    private var sleepTimer: Binding<Int?> {
        Binding(get: { playback.sleepTimerMinutes }, set: { playback.setSleepTimer($0) })
    }

    @ViewBuilder
    private var playbackSections: some View {
        Section("音乐播放") {
            Picker("默认播放音质", selection: quality) {
                ForEach(AudioQualityOption.allCases) { option in
                    Text(option.title).tag(option)
                }
            }
            .accessibilityIdentifier("settings.playback.quality")
            Button {
                playback.togglePlayMode()
            } label: {
                LabeledContent("播放模式", value: playback.playMode.title)
            }
            Picker("定时关闭", selection: sleepTimer) {
                Text("关闭").tag(Int?.none)
                ForEach([15, 30, 45, 60], id: \.self) { minutes in
                    Text("\(minutes) 分钟").tag(Int?.some(minutes))
                }
            }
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

    private var speed: Binding<Double> {
        Binding(get: { playback.tuning.speed }, set: { value in
            var tuning = playback.tuning
            tuning.speed = value
            playback.updateTuning(tuning)
        })
    }

    private var pitch: Binding<Int> {
        Binding(get: { playback.tuning.pitchSemitones }, set: { value in
            var tuning = playback.tuning
            tuning.pitchSemitones = value
            playback.updateTuning(tuning)
        })
    }

    @ViewBuilder
    private var audioSections: some View {
        Section("基础调音") {
            SettingsSliderRow(title: "播放倍速", valueText: String(format: "%.1fx", speed.wrappedValue), value: speed, range: 0.5...2.0, step: 0.1)
            Stepper(value: pitch, in: -6...6) {
                LabeledContent("升降调", value: pitch.wrappedValue == 0 ? "原调" : "\(pitch.wrappedValue) 半音")
            }
            Button("恢复默认") {
                playback.updateTuning(PlaybackTuning())
            }
            .disabled(playback.tuning.isDefault)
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

    @ViewBuilder
    private var downloadSections: some View {
        Section("下载配置") {
            LabeledContent("下载目录", value: "应用内存储")
            Picker("默认下载音质", selection: $downloadQuality) {
                ForEach(AudioQualityOption.allCases) { option in
                    Text(option.title).tag(option)
                }
            }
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
            Text("下载偏好保存在本地，实际下载服务待接入。")
        }
    }
}
