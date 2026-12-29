import CoreGraphics

enum MiniPlayerLayout: Hashable {
    case compact
    case tablet

    static let buttonSize: CGFloat = 44
    static let artworkSpacing: CGFloat = 10
    static let overlaySideMargin: CGFloat = 24
    static let overlayBottomMargin: CGFloat = 12
    static var scrollMargin: CGFloat { Self.tablet.height + overlayBottomMargin + 8 }

    static func overlay(availableWidth: CGFloat) -> Self {
        availableWidth >= 560 ? .tablet : .compact
    }

    var maxWidth: CGFloat { self == .tablet ? 780 : 460 }
    var height: CGFloat { self == .tablet ? 64 : 60 }
    var coverSize: CGFloat { self == .tablet ? 42 : 34 }
    var coverCornerRadius: CGFloat { self == .tablet ? 10 : 8 }
    var playIconSize: CGFloat { self == .tablet ? 36 : 30 }
    var skipIconSize: CGFloat { self == .tablet ? 29 : 23 }
    var leadingInset: CGFloat { self == .tablet ? 16 : 12 }
    var trailingInset: CGFloat { self == .tablet ? 16 : 8 }
    var sectionSpacing: CGFloat { self == .tablet ? 14 : 6 }
    var controlSpacing: CGFloat { self == .tablet ? 3 : 0 }

    var leadingControls: [MiniPlayerControl] {
        self == .tablet ? [.favorite, .previous, .playPause, .next, .mode] : []
    }

    var trailingControls: [MiniPlayerControl] {
        self == .tablet ? [.more, .queue] : [.playPause, .next]
    }

    func controlsWidth(_ controls: [MiniPlayerControl]) -> CGFloat {
        CGFloat(controls.count) * Self.buttonSize + CGFloat(max(0, controls.count - 1)) * controlSpacing
    }
}
