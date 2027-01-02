import SwiftUI

enum PlayerLyricStyle: String, CaseIterable, Identifiable, Sendable {
    case standard, accompanist, typewriter, ink, bounce, spotlight, neon, ocean

    var id: Self { self }

    var title: String {
        switch self {
        case .standard: "默认"
        case .accompanist: "Accompanist-Lyric"
        case .typewriter: "打字机"
        case .ink: "水墨流光"
        case .bounce: "律动弹跳"
        case .spotlight: "聚光灯"
        case .neon: "星尘霓虹"
        case .ocean: "海浪翻滚"
        }
    }

}

enum PlayerLyricAlignment: String, Codable, CaseIterable, Identifiable {
    case leading, center, trailing

    var id: Self { self }

    var title: String {
        switch self {
        case .leading: "左对齐"
        case .center: "居中"
        case .trailing: "右对齐"
        }
    }


}

struct PlayerLyricPreferences: DynamicProperty {
    static let fontSizeRange = 18.0...64.0

    @StoredPreference(PreferenceKeys.style) var style
    @StoredPreference(PreferenceKeys.inactiveOpacity) var inactiveOpacity
    @StoredPreference(PreferenceKeys.inactiveBlur) var inactiveBlur
    @StoredPreference(PreferenceKeys.outroEnabled) var outroEnabled
    @StoredPreference(PreferenceKeys.wordTiming) var wordTiming
    @StoredPreference(PreferenceKeys.wordScale) var wordScale
    @StoredPreference(PreferenceKeys.blurStrength) var blurStrength
    @StoredPreference(PreferenceKeys.fontSize) var fontSize
    @StoredPreference(PreferenceKeys.alignment) var alignment
    @StoredPreference(PreferenceKeys.framesPerSecond) var framesPerSecond
    @StoredPreference(PreferenceKeys.parameterData) private var parameterData

    func canvasStyle(
        secondary: PlayerLyricSecondaryMode, reduceMotion: Bool, untimed: Bool = false,
        parameters override: PlayerLyricStyleParameters? = nil
    ) -> PlayerLyricCanvasStyle {
        let parameters = override ?? parameters(for: style)
        return .init(style: style, parameters: parameters, fontSize: fontSize,
                     alignment: style == .accompanist ? parameters.accompanistAlignment : alignment,
                     inactiveOpacity: inactiveOpacity, inactiveBlur: inactiveBlur,
                     blurStrength: blurStrength, wordTiming: wordTiming, wordScale: wordScale,
                     framesPerSecond: framesPerSecond, secondary: secondary, reduceMotion: reduceMotion, untimed: untimed)
    }

    func parameters(for style: PlayerLyricStyle) -> PlayerLyricStyleParameters {
        return parameterData[style.rawValue] ?? .defaults(style)
    }

    func save(_ parameters: PlayerLyricStyleParameters, for style: PlayerLyricStyle) {
        var saved = parameterData
        saved[style.rawValue] = parameters
        parameterData = saved
    }
}
