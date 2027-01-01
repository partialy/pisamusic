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
    let usesDarkPreview: Bool
    private var preferences = PlayerLyricPreferences()
    @State private var previewStart = Date()

    init(usesDarkPreview: Bool = false) {
        self.usesDarkPreview = usesDarkPreview
    }

    var body: some View {
        Group {
            Section("预览") {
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
                Picker("渲染帧率上限", selection: preferences.$framesPerSecond) {
                    Text("跟随屏幕").tag(0)
                    Text("30 帧/秒").tag(30)
                    Text("60 帧/秒").tag(60)
                    Text("90 帧/秒").tag(90)
                    Text("120 帧/秒").tag(120)
                }
                Toggle("逐字歌词", isOn: preferences.$wordTiming)
                Toggle("长词强调", isOn: preferences.$longWordEmphasis)
                Toggle("非当前行模糊", isOn: preferences.$inactiveBlur)
            }
            PlayerLyricStyleParameterSection(style: preferences.style, parameters: Binding(
                get: { preferences.parameters(for: preferences.style) },
                set: { preferences.save($0, for: preferences.style) }
            ))
            Section("排版") {
                Picker("对齐方式", selection: preferences.$alignment) {
                    ForEach(PlayerLyricAlignment.allCases) { alignment in
                        Text(alignment.title).tag(alignment)
                    }
                }
                Slider(value: preferences.$fontSize, in: 18...36, step: 1) {
                    Text("字号")
                }
                LabeledContent("字号", value: "\(Int(preferences.fontSize)) pt")
                Slider(value: preferences.$inactiveOpacity, in: 0.15...0.7, step: 0.01) {
                    Text("非当前行不透明度")
                }
                LabeledContent("非当前行不透明度", value: "\(Int((preferences.inactiveOpacity * 100).rounded()))%")
            }
        }
        .onChange(of: preferences.style) { _, _ in previewStart = .now }
    }

    private var preview: some View {
        let parameters = preferences.parameters(for: preferences.style)
        let isAccompanist = preferences.style == .accompanist
        let size = isAccompanist ? parameters.accompanistFontSize : preferences.fontSize
        let alignment = isAccompanist ? parameters.accompanistAlignment : preferences.alignment
        let words = [
            LyricWordTiming(text: "带着", start: 0, duration: 0.7),
            LyricWordTiming(text: "微光 ", start: 0.7, duration: 1.1),
            LyricWordTiming(text: "奔向远方", start: 1.8, duration: 1.3)
        ]
        let line = LyricLine(id: "settings-preview", time: 0, text: words.map(\.text).joined(), words: preferences.wordTiming ? words : nil)
        return VStack(alignment: alignment.viewAlignment.horizontal, spacing: 10) {
            PlayerLyricEffectText(
                line: line,
                end: 4,
                font: .system(size: size + 4, weight: isAccompanist && !parameters.bold ? .regular : .bold),
                style: preferences.style,
                emphasizesLongWords: preferences.longWordEmphasis,
                framesPerSecond: preferences.framesPerSecond,
                animates: true,
                position: { max(0, $0.timeIntervalSince(previewStart)).truncatingRemainder(dividingBy: 4) }
            )

            Text("风吹过安静的街道")
                .font(.system(size: size, weight: isAccompanist && !parameters.bold ? .regular : .bold))
                .foregroundStyle(.white.opacity(preferences.inactiveOpacity))
                .blur(radius: preferences.inactiveBlur ? 1.5 : 0)
        }
        .multilineTextAlignment(alignment.textAlignment)
        .frame(maxWidth: .infinity, alignment: alignment.viewAlignment)
        .padding(.vertical, 8)
    }
}
