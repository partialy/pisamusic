import SwiftUI

/// 设置详情的类型化内部路由，独立于发起设置的主页面导航栈。
enum SettingsSubpage: Hashable {
    case playbackQuality
    case sleepTimer
    case audioTuning
    case lyricEditor
    case downloadQuality
    case flowBackground
    case flowParameter(SettingsFlowParameter)

    var title: String {
        switch self {
        case .playbackQuality: "默认播放音质"
        case .sleepTimer: "定时关闭"
        case .audioTuning: "基础调音"
        case .lyricEditor: "歌词样式与排版"
        case .downloadQuality: "默认下载音质"
        case .flowBackground: "流光背景"
        case .flowParameter(let parameter): parameter.title
        }
    }
}

enum SettingsFlowParameter: String, CaseIterable, Identifiable {
    case glow, amplitude, speed

    var id: Self { self }

    var title: String {
        switch self {
        case .glow: "光晕强度"
        case .amplitude: "流动幅度"
        case .speed: "流动速度"
        }
    }

    var keyPath: WritableKeyPath<FlowBackgroundConfig, Double> {
        switch self {
        case .glow: \.glowIntensity
        case .amplitude: \.motionAmplitude
        case .speed: \.speedMultiplier
        }
    }

    var range: ClosedRange<Double> {
        switch self {
        case .glow: 0.1...1
        case .amplitude: 0...1
        case .speed: 0.2...2
        }
    }

    var step: Double { self == .speed ? 0.1 : 0.05 }

    func formatted(_ value: Double) -> String {
        self == .speed ? String(format: "%.1fx", value) : "\(Int((value * 100).rounded()))%"
    }
}

struct SettingsNavigationState {
    private(set) var category: SettingsCategory = .appearance
    private(set) var path: [SettingsSubpage] = []
    private(set) var showsCompactDetail = false

    var currentPage: SettingsSubpage? { path.last }
    var title: String { currentPage?.title ?? category.title }
    var hasDetailHistory: Bool { !path.isEmpty }

    mutating func select(_ category: SettingsCategory) {
        self.category = category
        path.removeAll()
        showsCompactDetail = true
    }

    mutating func push(_ page: SettingsSubpage) {
        guard path.last != page else { return }
        path.append(page)
        showsCompactDetail = true
    }

    mutating func goBack() {
        if !path.isEmpty {
            path.removeLast()
        } else {
            showsCompactDetail = false
        }
    }
}

extension EnvironmentValues {
    @Entry var openSettingsDetail: (SettingsSubpage) -> Void = { _ in }
}
