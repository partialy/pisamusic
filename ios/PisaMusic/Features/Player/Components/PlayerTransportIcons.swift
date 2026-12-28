import SwiftUI

/// 连续插值播放三角与暂停双柱，播放状态变化时可从当前形态反向接续。
struct PlayerPlayPauseIcon: View {
    let isPlaying: Bool
    let size: CGFloat

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        let shape = PlayPauseMorphShape(progress: isPlaying ? 1 : 0)
        shape
            .fill(.foreground)
            .overlay {
                shape.stroke(
                    .foreground,
                    style: StrokeStyle(
                        lineWidth: size * 2 * PlayPauseMorphShape.glyphScale / 24,
                        lineCap: .round,
                        lineJoin: .round
                    )
                )
            }
            .frame(width: size, height: size)
            .animation(reduceMotion ? nil : .spring(response: 0.30, dampingFraction: 0.83), value: isPlaying)
            .accessibilityHidden(true)
    }
}

/// 复用 PM 的播放与暂停矢量轮廓；两个子路径的顶点一一对应。
private struct PlayPauseMorphShape: Shape {
    var progress: CGFloat

    static let glyphScale: CGFloat = 1.45

    private static let playContours: [[CGPoint]] = [
        [
            CGPoint(x: 13, y: 15), CGPoint(x: 8, y: 18),
            CGPoint(x: 8, y: 6), CGPoint(x: 13, y: 9),
            CGPoint(x: 13, y: 9)
        ],
        [
            CGPoint(x: 13, y: 9), CGPoint(x: 18, y: 12),
            CGPoint(x: 18, y: 12), CGPoint(x: 13, y: 15),
            CGPoint(x: 13, y: 15)
        ]
    ]

    private static let pauseContours: [[CGPoint]] = [
        [
            CGPoint(x: 9, y: 18), CGPoint(x: 7, y: 18),
            CGPoint(x: 7, y: 6), CGPoint(x: 9, y: 6),
            CGPoint(x: 9, y: 18)
        ],
        [
            CGPoint(x: 15, y: 6), CGPoint(x: 17, y: 6),
            CGPoint(x: 17, y: 18), CGPoint(x: 15, y: 18),
            CGPoint(x: 15, y: 6)
        ]
    ]

    var animatableData: CGFloat {
        get { progress }
        set { progress = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let fraction = min(max(progress, 0), 1)
        let scale = min(rect.width, rect.height) * Self.glyphScale / 24
        var path = Path()

        for (play, pause) in zip(Self.playContours, Self.pauseContours) {
            let points = zip(play, pause).map { start, end in
                let x = start.x + (end.x - start.x) * fraction
                let y = start.y + (end.y - start.y) * fraction
                return CGPoint(
                    x: rect.midX + (x - 12) * scale,
                    y: rect.midY + (y - 12) * scale
                )
            }
            path.addLines(points)
            path.closeSubpath()
        }

        return path
    }
}

/// 播控专用系统实心双三角图标，迷你播放器和转场共享相同造型。
struct PlayerSkipIcon: View {
    enum Direction {
        case previous
        case next
    }

    let direction: Direction
    let size: CGFloat

    var body: some View {
        Image(systemName: direction == .previous ? "backward.fill" : "forward.fill")
            .font(.system(size: size, weight: .semibold))
            .symbolRenderingMode(.monochrome)
            .accessibilityHidden(true)
    }
}

#if DEBUG
#Preview("播放 / 暂停动效") {
    @Previewable @State var isPlaying = false

    VStack(spacing: 28) {
        HStack(spacing: 28) {
            PlayerSkipIcon(direction: .previous, size: 28)
            Button {
                isPlaying.toggle()
            } label: {
                PlayerPlayPauseIcon(isPlaying: isPlaying, size: 44)
                    .frame(width: 60, height: 60)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressScaleButtonStyle())
            .accessibilityLabel(isPlaying ? "暂停" : "播放")
            PlayerSkipIcon(direction: .next, size: 28)
        }

        HStack(spacing: 8) {
            Button {
                isPlaying.toggle()
            } label: {
                PlayerPlayPauseIcon(isPlaying: isPlaying, size: 26)
                    .frame(width: 42, height: 42)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressScaleButtonStyle())
            .accessibilityLabel(isPlaying ? "暂停" : "播放")
            PlayerSkipIcon(direction: .next, size: 20)
                .frame(width: 42, height: 42)
        }
    }
    .foregroundStyle(.primary)
    .padding(24)
}
#endif
