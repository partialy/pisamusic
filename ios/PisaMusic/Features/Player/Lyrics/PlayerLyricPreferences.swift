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
    static let fontSizeRange = 18.0...48.0

    @AppStorage("pisa.player.lyrics.style") var style = PlayerLyricStyle.standard
    @AppStorage("pisa.player.lyrics.inactiveOpacity") var inactiveOpacity = 0.38
    @AppStorage("pisa.player.lyrics.inactiveBlur") var inactiveBlur = true
    @AppStorage("pisa.player.lyrics.outroEnabled") var outroEnabled = true
    @AppStorage("pisa.player.lyrics.wordTiming") var wordTiming = true
    @AppStorage("pisa.player.lyrics.wordScale") var wordScale = false
    @AppStorage("pisa.player.lyrics.blurStrength") var blurStrength = 3.0
    @AppStorage("pisa.player.lyrics.fontSize") var fontSize = 28.0
    @AppStorage("pisa.player.lyrics.alignment") var alignment = PlayerLyricAlignment.leading
    @AppStorage("pisa.player.lyrics.fps") var framesPerSecond = 0
    @AppStorage("pisa.player.lyrics.parameters") private var parameterData = Data()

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
        let saved = try? JSONDecoder().decode([String: PlayerLyricStyleParameters].self, from: parameterData)
        return saved?[style.rawValue] ?? .defaults(style)
    }

    func save(_ parameters: PlayerLyricStyleParameters, for style: PlayerLyricStyle) {
        var saved = (try? JSONDecoder().decode([String: PlayerLyricStyleParameters].self, from: parameterData)) ?? [:]
        saved[style.rawValue] = parameters
        if let data = try? JSONEncoder().encode(saved) { parameterData = data }
    }
}
