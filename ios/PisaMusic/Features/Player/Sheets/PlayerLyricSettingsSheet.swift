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
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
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
                Toggle("片尾粒子效果", isOn: preferences.$outroEnabled)
                Toggle("逐字缩放", isOn: preferences.$wordScale)
                Toggle("非当前行模糊", isOn: preferences.$inactiveBlur)
                if preferences.inactiveBlur {
                    Stepper("模糊强度：\(Int(preferences.blurStrength))", value: preferences.$blurStrength, in: 1...6)
                }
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
        let words = [
            LyricWordTiming(text: "带着", start: 0, duration: 0.7),
            LyricWordTiming(text: "微光 ", start: 0.7, duration: 1.1),
            LyricWordTiming(text: "奔向远方", start: 1.8, duration: 1.3)
        ]
        let lines = [
            LyricLine(id:"settings-preview-1",time:0,text:words.map(\.text).joined(),
                      translation:"测试译文",words:words,endTime:3.1),
            LyricLine(id:"settings-preview-2",time:3.4,text:"风吹过安静的街道",translation:"第二行测试"),
            LyricLine(id:"settings-preview-3",time:6.4,text:"远方的灯光逐渐亮起")
        ]
        return PlayerLyricCanvasViewport(lines:lines,style:preferences.canvasStyle(secondary:.translation,reduceMotion:reduceMotion),
            isPlaying:true,renderingActive:scenePhase == .active,position:{max(0,Date().timeIntervalSince(previewStart)).truncatingRemainder(dividingBy:9)})
            .frame(height:220)
            .clipped()
    }
}
