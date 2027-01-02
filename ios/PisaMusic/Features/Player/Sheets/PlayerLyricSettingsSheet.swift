import SwiftUI

struct PlayerLyricSettingsSheet: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Form {
                PlayerLyricSettingsContent()
            }
            .navigationTitle("歌词设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}

/// 播放器弹层与设置中心共享歌词预览、排版及样式配置。
struct PlayerLyricSettingsContent: View {
    private struct SliderDraft {
        let style: PlayerLyricStyle
        var fontSize: Double?
        var inactiveOpacity: Double?
        var parameters: PlayerLyricStyleParameters?
    }

    let usesDarkPreview: Bool
    private var preferences = PlayerLyricPreferences()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var draft: SliderDraft?

    init(usesDarkPreview: Bool = false) {
        self.usesDarkPreview = usesDarkPreview
    }

    var body: some View {
        let fontSize = sliderBinding(preferences.$fontSize, draft: \.fontSize)
        let opacity = sliderBinding(preferences.$inactiveOpacity, draft: \.inactiveOpacity)
        Group {
            Section("预览") {
                let preview = PlayerLyricSettingsPreview(style: previewStyle, isEditing: draft != nil)
                if usesDarkPreview {
                    preview
                        .padding(16)
                        .background(Color(red: 0.09, green: 0.13, blue: 0.2), in: RoundedRectangle(cornerRadius: 16))
                } else {
                    preview
                }
            }
            Section("效果") {
                Picker("歌词样式", selection: preferences.$style) {
                    ForEach(PlayerLyricStyle.allCases) { style in
                        Text(style.title).tag(style)
                    }
                }
                .onChange(of: preferences.style) { _, _ in commitDraft() }
                Picker("渲染帧率上限", selection: preferences.$framesPerSecond) {
                    Text("跟随屏幕").tag(0)
                    Text("30 帧/秒").tag(30)
                    Text("60 帧/秒").tag(60)
                    Text("90 帧/秒").tag(90)
                    Text("120 帧/秒").tag(120)
                }
                Toggle("逐字歌词", isOn: preferences.$wordTiming)
                Toggle("片尾粒子效果", isOn: preferences.$outroEnabled)
                Toggle("逐字缩放", isOn: preferences.$wordScale)
                Toggle("非当前行模糊", isOn: preferences.$inactiveBlur)
                if preferences.inactiveBlur {
                    Stepper("模糊强度：\(Int(preferences.blurStrength))", value: preferences.$blurStrength, in: 1...6)
                }
            }
            PlayerLyricStyleParameterSection(
                style: preferences.style, parameters: sliderBinding(savedParameters, draft: \.parameters),
                onEditingChanged: sliderEditingChanged)
            Section("排版") {
                Picker("对齐方式", selection: preferences.$alignment) {
                    ForEach(PlayerLyricAlignment.allCases) { alignment in
                        Text(alignment.title).tag(alignment)
                    }
                }
                SettingsSliderRow(
                    title: "字号", valueText: "\(Int(fontSize.wrappedValue)) pt", value: fontSize,
                    range: PlayerLyricPreferences.fontSizeRange, step: 1, onEditingChanged: sliderEditingChanged)
                SettingsSliderRow(
                    title: "非当前行不透明度", valueText: "\(Int((opacity.wrappedValue * 100).rounded()))%", value: opacity,
                    range: 0.15...0.7, step: 0.01, onEditingChanged: sliderEditingChanged)
            }
        }
    }

    private var savedParameters: Binding<PlayerLyricStyleParameters> {
        let style = preferences.style
        return Binding(get: { preferences.parameters(for: style) }, set: { preferences.save($0, for: style) })
    }

    private var previewStyle: PlayerLyricCanvasStyle {
        var style = preferences.canvasStyle(
            secondary: .translation, reduceMotion: reduceMotion || draft != nil, parameters: draft?.parameters)
        if let fontSize = draft?.fontSize { style.fontSize = fontSize }
        if let inactiveOpacity = draft?.inactiveOpacity { style.inactiveOpacity = inactiveOpacity }
        return style
    }

    private func sliderBinding<Value: Equatable>(
        _ saved: Binding<Value>, draft keyPath: WritableKeyPath<SliderDraft, Value?>
    ) -> Binding<Value> {
        Binding {
            draft?[keyPath: keyPath] ?? saved.wrappedValue
        } set: { value in
            if draft != nil {
                if draft?[keyPath: keyPath] != value { draft?[keyPath: keyPath] = value }
            } else if saved.wrappedValue != value {
                // VoiceOver 和键盘调整可能没有持续拖动阶段。
                saved.wrappedValue = value
            }
        }
    }

    private func sliderEditingChanged(_ editing: Bool) {
        // 拖动只更新预览，松手再同步实际播放器及持久化。
        if editing {
            if draft == nil { draft = SliderDraft(style: preferences.style) }
        } else {
            commitDraft()
        }
    }

    private func commitDraft() {
        guard let draft else { return }
        if let fontSize = draft.fontSize, preferences.fontSize != fontSize { preferences.fontSize = fontSize }
        if let opacity = draft.inactiveOpacity, preferences.inactiveOpacity != opacity {
            preferences.inactiveOpacity = opacity
        }
        if let parameters = draft.parameters, preferences.parameters(for: draft.style) != parameters {
            preferences.save(parameters, for: draft.style)
        }
        self.draft = nil
    }
}

private struct PlayerLyricSettingsPreview: View {
    let style: PlayerLyricCanvasStyle
    let isEditing: Bool
    @Environment(\.scenePhase) private var scenePhase
    @State private var previewStart = Date()
    @State private var isVisible = true

    private static let sampleTime = 1.4
    private static let lines: [LyricLine] = {
        let words = [
            LyricWordTiming(text: "带着", start: 0, duration: 0.7),
            LyricWordTiming(text: "微光", start: 0.7, duration: 1.1),
            LyricWordTiming(text: "前行", start: 1.8, duration: 1.3),
        ]
        return [
            LyricLine(
                id: "settings-preview-1", time: 0, text: words.map(\.text).joined(),
                translation: "模拟译文", words: words, endTime: 3.1),
            LyricLine(id: "settings-preview-2", time: 3.4, text: "风吹过街道"),
            LyricLine(id: "settings-preview-3", time: 6.4, text: "远方亮起灯光"),
        ]
    }()

    var body: some View {
        PlayerLyricCanvasViewport(
            lines: Self.lines, style: style,
            isPlaying: !isEditing, renderingActive: isVisible && scenePhase == .active,
            position: {
                if isEditing { return Self.sampleTime }
                return max(0, Date().timeIntervalSince(previewStart)).truncatingRemainder(dividingBy: 9)
            }
        )
        .frame(height: 220)
        .clipped()
        .allowsHitTesting(false)
        .onScrollVisibilityChange(threshold: 0.1) { isVisible = $0 }
        .onChange(of: style.style) { _, _ in previewStart = .now }
        .onChange(of: isEditing) { _, editing in
            if !editing { previewStart = .now.addingTimeInterval(-Self.sampleTime) }
        }
    }
}
