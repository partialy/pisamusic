import SwiftUI

/// 实际设置项的子页面复用播放器状态与本地偏好，由设置内的路由负责层级返回。
struct SettingsNestedSections: View {
    let page: SettingsSubpage

    @Environment(PlaybackStore.self) private var playback
    @AppStorage("pisa.settings.download.quality") private var downloadQuality = AudioQualityOption.lossless

    var body: some View {
        switch page {
        case .playbackQuality:
            qualityOptions(selected: playback.selectedQuality, onSelect: playback.selectQuality)
        case .sleepTimer:
            sleepOptions
        case .audioTuning:
            tuningSections
        case .lyricEditor:
            PlayerLyricSettingsContent(usesDarkPreview: true)
        case .downloadQuality:
            qualityOptions(selected: downloadQuality, onSelect: { downloadQuality = $0 })
        case .flowBackground:
            flowSections
        case .flowParameter(let parameter):
            flowParameterSections(parameter)
        }
    }

    private func qualityOptions(
        selected: AudioQualityOption,
        onSelect: @escaping (AudioQualityOption) -> Void
    ) -> some View {
        Section("音质") {
            ForEach(AudioQualityOption.allCases) { option in
                optionRow(option.title, detail: option.detail, selected: selected == option) {
                    onSelect(option)
                }
            }
        }
    }

    private var sleepOptions: some View {
        Section("关闭时间") {
            optionRow("关闭定时", selected: playback.sleepTimerMinutes == nil) {
                playback.setSleepTimer(nil)
            }
            ForEach([15, 30, 45, 60], id: \.self) { minutes in
                optionRow("\(minutes) 分钟后", selected: playback.sleepTimerMinutes == minutes) {
                    playback.setSleepTimer(minutes)
                }
            }
        }
    }

    private func optionRow(
        _ title: String,
        detail: String? = nil,
        selected: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title)
                        .foregroundStyle(PisaTheme.text)
                    if let detail {
                        Text(detail)
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                    }
                }
                Spacer()
                if selected {
                    PisaIcon("checkmark", size: 22)
                        .foregroundStyle(PisaTheme.brand)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
        .accessibilityAddTraits(selected ? .isSelected : [])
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
    private var tuningSections: some View {
        Section("基础调音") {
            SettingsSliderRow(title: "播放倍速", valueText: String(format: "%.1fx", speed.wrappedValue), value: speed, range: 0.5...2.0, step: 0.1)
            Stepper(value: pitch, in: -6...6) {
                LabeledContent("升降调", value: pitch.wrappedValue == 0 ? "原调" : "\(pitch.wrappedValue) 半音")
            }
        }
        Section {
            Button("恢复默认") { playback.updateTuning(PlaybackTuning()) }
                .disabled(playback.tuning.isDefault)
        }
    }

    private func flow(_ parameter: SettingsFlowParameter) -> Binding<Double> {
        Binding(get: { playback.flowBackgroundConfig[keyPath: parameter.keyPath] }, set: { value in
            var config = playback.flowBackgroundConfig
            config[keyPath: parameter.keyPath] = value
            playback.updateFlowBackgroundConfig(config)
        })
    }

    @ViewBuilder
    private var flowSections: some View {
        Section("实时背景") {
            ForEach(SettingsFlowParameter.allCases) { parameter in
                SettingsNavigationRow(
                    title: parameter.title,
                    value: parameter.formatted(flow(parameter).wrappedValue),
                    destination: .flowParameter(parameter)
                )
            }
        }
        Section {
            Button("恢复默认") { playback.updateFlowBackgroundConfig(FlowBackgroundConfig()) }
        }
    }

    @ViewBuilder
    private func flowParameterSections(_ parameter: SettingsFlowParameter) -> some View {
        let value = flow(parameter)
        Section {
            SettingsSliderRow(
                title: parameter.title,
                valueText: parameter.formatted(value.wrappedValue),
                value: value,
                range: parameter.range,
                step: parameter.step
            )
        } footer: {
            Text("调整将实时应用于播放页流光背景。")
        }
        Section {
            Button("恢复默认") {
                value.wrappedValue = FlowBackgroundConfig()[keyPath: parameter.keyPath]
            }
        }
    }
}
