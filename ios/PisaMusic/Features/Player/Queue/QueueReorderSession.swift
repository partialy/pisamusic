import CoreGraphics
import Foundation

/// 拖动期间只调整展示位置，松手时再提交一次队列重排。
struct QueueReorderSession {
    let id = UUID()
    let queueID: UUID
    let tracks: [TrackSummary]
    let sourceIndex: Int
    let grabOffset: CGFloat
    var targetIndex: Int
    var fingerY: CGFloat
    var centerY: CGFloat
    var isSettling = false

    init(queueID: UUID, tracks: [TrackSummary], sourceIndex: Int, fingerY: CGFloat, scrollOffset: CGFloat, rowHeight: CGFloat) {
        self.queueID = queueID
        self.tracks = tracks
        self.sourceIndex = sourceIndex
        targetIndex = sourceIndex
        self.fingerY = fingerY
        centerY = (CGFloat(sourceIndex) + 0.5) * rowHeight - scrollOffset
        grabOffset = centerY - fingerY
    }

    mutating func update(fingerY: CGFloat, scrollOffset: CGFloat, rowHeight: CGFloat, viewportHeight: CGFloat) {
        self.fingerY = fingerY
        let half = rowHeight * 0.5
        centerY = min(max(half, viewportHeight - half), max(half, fingerY + grabOffset))
        targetIndex = min(tracks.count - 1, max(0, Int((centerY + scrollOffset) / rowHeight)))
    }

    func offset(for index: Int, rowHeight: CGFloat) -> CGFloat {
        if sourceIndex < targetIndex && (sourceIndex + 1...targetIndex).contains(index) {
            return -rowHeight
        }
        if targetIndex < sourceIndex && (targetIndex..<sourceIndex).contains(index) {
            return rowHeight
        }
        return 0
    }

    var destination: Int {
        targetIndex > sourceIndex ? targetIndex + 1 : targetIndex
    }

    func scrollDelta(viewportHeight: CGFloat) -> CGFloat {
        let edge = min(64, viewportHeight * 0.25)
        guard edge > 0 else { return 0 }
        if fingerY < edge {
            return -min(6, (edge - fingerY) / edge * 6)
        }
        if fingerY > viewportHeight - edge {
            return min(6, (fingerY - viewportHeight + edge) / edge * 6)
        }
        return 0
    }
}
