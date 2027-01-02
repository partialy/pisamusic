import SwiftUI

/// 原生流式自动换行布局，子视图按自身理想宽度排列并自动折行，单周期内缓存测量结果。
struct FlowLayout: Layout {
    var horizontalSpacing: CGFloat = 8
    var verticalSpacing: CGFloat = 8

    struct Cache {
        struct Placement {
            let index: Int
            let x: CGFloat
            let y: CGFloat
            let size: CGSize
        }

        var width: CGFloat = -1
        var totalHeight: CGFloat = 0
        var totalWidth: CGFloat = 0
        var placements: [Placement] = []
    }

    func makeCache(subviews: Subviews) -> Cache {
        Cache()
    }

    func updateCache(_ cache: inout Cache, subviews: Subviews) {
        cache.width = -1
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Cache) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        computeLayout(maxWidth: maxWidth, subviews: subviews, cache: &cache)
        return CGSize(
            width: proposal.width ?? cache.totalWidth,
            height: cache.totalHeight
        )
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout Cache) {
        computeLayout(maxWidth: bounds.width, subviews: subviews, cache: &cache)
        for placement in cache.placements where placement.index < subviews.count {
            let origin = CGPoint(x: bounds.minX + placement.x, y: bounds.minY + placement.y)
            subviews[placement.index].place(
                at: origin,
                anchor: .topLeading,
                proposal: ProposedViewSize(placement.size)
            )
        }
    }

    private func computeLayout(maxWidth: CGFloat, subviews: Subviews, cache: inout Cache) {
        guard cache.width != maxWidth || cache.placements.count != subviews.count else { return }
        cache.width = maxWidth
        cache.placements.removeAll(keepingCapacity: true)

        guard !subviews.isEmpty else {
            cache.totalWidth = 0
            cache.totalHeight = 0
            return
        }

        let itemProposal = maxWidth.isFinite
            ? ProposedViewSize(width: maxWidth, height: nil)
            : .unspecified

        var rowIndices: [Int] = []
        var rowSizes: [CGSize] = []
        var rowWidth: CGFloat = 0
        var rowHeight: CGFloat = 0
        var currentY: CGFloat = 0
        var widestRow: CGFloat = 0

        func flushRow() {
            guard !rowIndices.isEmpty else { return }
            var currentX: CGFloat = 0
            for (offset, index) in rowIndices.enumerated() {
                let size = rowSizes[offset]
                let y = currentY + (rowHeight - size.height) * 0.5
                cache.placements.append(.init(index: index, x: currentX, y: y, size: size))
                currentX += size.width + horizontalSpacing
            }
            widestRow = max(widestRow, rowWidth)
            currentY += rowHeight + verticalSpacing
            rowIndices.removeAll(keepingCapacity: true)
            rowSizes.removeAll(keepingCapacity: true)
            rowWidth = 0
            rowHeight = 0
        }

        for index in subviews.indices {
            var size = subviews[index].sizeThatFits(itemProposal)
            if maxWidth.isFinite {
                size.width = min(size.width, maxWidth)
            }
            let needed = rowIndices.isEmpty ? size.width : rowWidth + horizontalSpacing + size.width
            if !rowIndices.isEmpty, maxWidth.isFinite, needed > maxWidth {
                flushRow()
            }
            rowIndices.append(index)
            rowSizes.append(size)
            rowWidth = rowIndices.count == 1 ? size.width : rowWidth + horizontalSpacing + size.width
            rowHeight = max(rowHeight, size.height)
        }
        flushRow()

        cache.totalWidth = widestRow
        cache.totalHeight = max(0, currentY - verticalSpacing)
    }
}
