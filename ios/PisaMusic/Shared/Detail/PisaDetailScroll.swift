import SwiftUI

/// 详情页统一滚动安全区及原生吸顶 Section，业务仅提供内容和工具栏。
struct PisaDetailScroll<Content: View>: View {
    var contentWidth: CGFloat? = nil
    var maximumTrackedOffset: CGFloat = .infinity
    var onOffsetChange: (CGFloat) -> Void = { _ in }
    @ViewBuilder var content: () -> Content

    @Environment(\.dockScrollMargin) private var dockScrollMargin

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0, pinnedViews: [.sectionHeaders]) {
                content()
            }
            .frame(width: contentWidth)
            .frame(maxWidth: .infinity)
            .padding(.bottom, 12)
        }
        .onScrollGeometryChange(for: CGFloat.self) { geometry in
            min(maximumTrackedOffset, max(0, geometry.contentOffset.y + geometry.contentInsets.top))
        } action: { _, offset in
            onOffsetChange(offset)
        }
        .scrollDismissesKeyboard(.interactively)
        .contentMargins(.bottom, dockScrollMargin, for: .scrollContent)
        .scrollEdgeEffectStyle(.soft, for: .bottom)
    }
}
