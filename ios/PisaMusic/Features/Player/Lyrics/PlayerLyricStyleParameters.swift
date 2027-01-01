import SwiftUI
import UIKit

enum PlayerLyricPosition: String, Codable, CaseIterable, Identifiable {
    case top, center, bottom
    var id: Self { self }
    var title: String {
        switch self {
        case .top: "顶部"
        case .center: "居中"
        case .bottom: "底部"
        }
    }
    var fraction: CGFloat {
        switch self {
        case .top: 0
        case .center: 0.5
        case .bottom: 1
        }
    }
}

/// 与 Android 歌词特效参数对应的独立配置，每种样式各自保存。
struct PlayerLyricStyleParameters: Codable, Equatable {
    var unlit = 0x5CF1F5F9
    var sung = 0xFFFFFFFF
    var accent = 0xFFFFFFFF
    var glow = 0xFFFFFFFF
    var duration = 0.7
    var lift = 2.5
    var scale = 1.09
    var feather = 6.0
    var flowSpeed = 1.0
    var blur = 4.0
    var cursor = true
    var waveLine = true
    var sway = true
    var accompanistFontSize = 34.0
    var accompanistAlignment = PlayerLyricAlignment.leading
    var accompanistPosition = PlayerLyricPosition.top
    var bold = true
    var additive = true
    var dotsCount = 3
    var dotsSize = 16.0
    var dotsSpacing = 12.0
    var dotsColor = 0xFFFFFFFF

    static func defaults(_ style: PlayerLyricStyle) -> Self {
        var value = Self()
        switch style {
        case .standard: value.unlit = 0x70FFFFFF
        case .accompanist: value.unlit = 0x8FFFFFFF; value.lift = 3.5; value.blur = 0
        case .typewriter: value.sung = 0xFF38BDF8; value.accent = 0xFF7DD3FC; value.duration = 0.6
        case .ink:
            value.sung = 0xFF2897FF; value.accent = 0xFF67E8F9; value.feather = 16; value.duration = 0.95
        case .bounce:
            value.sung = 0xFF20B46B; value.accent = 0xFF34D399; value.lift = 7; value.scale = 1.14
        case .spotlight:
            value.unlit = 0x57F1F5F9; value.sung = 0xFFF8FAFC; value.glow = 0xEB38BDF8; value.scale = 1.07
        case .neon:
            value.unlit = 0x57F1F5F9; value.sung = 0xFF20B46B; value.accent = 0xFF38BDF8; value.glow = 0xFFA78BFA; value.duration = 0.65
        case .ocean:
            value.unlit = 0x57F1F5F9; value.sung = 0xFF38BDF8; value.accent = 0xFFE0F7FF; value.glow = 0xE038BDF8; value.lift = 13
        }
        return value
    }

    static func color(_ argb: Int) -> Color {
        Color(red: Double((argb >> 16) & 255) / 255, green: Double((argb >> 8) & 255) / 255,
              blue: Double(argb & 255) / 255, opacity: Double((argb >> 24) & 255) / 255)
    }

    static func argb(_ color: Color) -> Int {
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        guard UIColor(color).getRed(&red, green: &green, blue: &blue, alpha: &alpha) else { return 0xFFFFFFFF }
        return Int(alpha * 255) << 24 | Int(red * 255) << 16 | Int(green * 255) << 8 | Int(blue * 255)
    }
}

struct PlayerLyricStyleParameterSection: View {
    let style: PlayerLyricStyle
    @Binding var parameters: PlayerLyricStyleParameters

    var body: some View {
        if style != .standard {
            Section("样式参数") {
                color("文字颜色", \.sung)
                if style != .typewriter && style != .accompanist { color("未唱颜色", \.unlit) }
                if style != .accompanist { color("高亮颜色", \.accent) }
                switch style {
                case .typewriter:
                    slider("行揭示时长", \.duration, 0.15...1.5, step: 0.05, unit: "秒")
                    Toggle("显示光标", isOn: $parameters.cursor)
                case .ink:
                    slider("羽化宽度", \.feather, 6...36, step: 1)
                    slider("上浮距离", \.lift, 0...8, step: 0.5)
                    slider("行扫光时长", \.duration, 0.2...2, step: 0.05, unit: "秒")
                case .bounce:
                    slider("弹跳高度", \.lift, 2...16, step: 1)
                    slider("弹跳缩放", \.scale, 1...1.3, step: 0.01)
                case .spotlight:
                    color("辉光颜色", \.glow)
                    slider("模糊强度", \.blur, 0...8, step: 0.5)
                    slider("高亮缩放", \.scale, 1...1.25, step: 0.01)
                case .neon:
                    color("渐变终点", \.glow)
                    slider("行揭示时长", \.duration, 0.15...1.5, step: 0.05, unit: "秒")
                    slider("流光速度", \.flowSpeed, 0...2, step: 0.1)
                case .ocean:
                    color("辉光颜色", \.glow)
                    slider("波峰高度", \.lift, 4...24, step: 1)
                    Toggle("显示波浪线", isOn: $parameters.waveLine)
                    Toggle("文字摇摆", isOn: $parameters.sway)
                case .accompanist:
                    Picker("对齐方式", selection: $parameters.accompanistAlignment) {
                        ForEach(PlayerLyricAlignment.allCases) { Text($0.title).tag($0) }
                    }
                    Picker("跟随位置", selection: $parameters.accompanistPosition) {
                        ForEach(PlayerLyricPosition.allCases) { Text($0.title).tag($0) }
                    }
                    slider("字号", \.accompanistFontSize, 18...70, step: 1, unit: "pt")
                    Toggle("粗体", isOn: $parameters.bold)
                    Toggle("叠加混合", isOn: $parameters.additive)
                    slider("模糊强度", \.blur, 0...6, step: 1)
                    Stepper("间奏圆点：\(parameters.dotsCount)", value: $parameters.dotsCount, in: 0...5)
                    slider("圆点大小", \.dotsSize, 8...24, step: 1)
                    slider("圆点间距", \.dotsSpacing, 4...20, step: 1)
                    color("圆点颜色", \.dotsColor)
                case .standard: EmptyView()
                }
                Button("恢复样式默认值") { parameters = .defaults(style) }
            }
        }
    }

    private func color(_ label: String, _ key: WritableKeyPath<PlayerLyricStyleParameters, Int>) -> some View {
        ColorPicker(label, selection: Binding(get: {
            PlayerLyricStyleParameters.color(parameters[keyPath: key])
        }, set: { parameters[keyPath: key] = PlayerLyricStyleParameters.argb($0) }))
    }

    private func slider(_ label: String, _ key: WritableKeyPath<PlayerLyricStyleParameters, Double>,
                        _ range: ClosedRange<Double>, step: Double, unit: String = "") -> some View {
        VStack(alignment: .leading) {
            LabeledContent(label, value: parameters[keyPath: key].formatted(.number.precision(.fractionLength(0...2))) + unit)
            Slider(value: Binding(get: { parameters[keyPath: key] }, set: { parameters[keyPath: key] = $0 }),
                   in: range, step: step)
                .accessibilityLabel(label)
        }
    }
}
