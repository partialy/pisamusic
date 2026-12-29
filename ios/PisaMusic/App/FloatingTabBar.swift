import SwiftUI
import UIKit

/// 单个选中胶囊复用同一位置动画，手指拖动时仅更新临时坐标。
struct FloatingTabBar: View {
    @Environment(AppRouter.self) private var router
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .caption2) private var itemHeight: CGFloat = 48
    @GestureState private var drag: DragState? = nil

    private struct DragState: Equatable {
        var location: CGFloat?
    }

    private let tabs = AppTab.primaryTabs
    private let spacing: CGFloat = 4

    private var spring: Animation? {
        reduceMotion ? nil : .spring(response: 0.34, dampingFraction: 0.79)
    }

    var body: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            let itemWidth = max(0, (width - spacing * CGFloat(tabs.count - 1)) / CGFloat(tabs.count))
            let step = itemWidth + spacing
            let selectedIndex = tabs.firstIndex(of: router.selectedPrimaryTab) ?? 0
            let selectedCenter = itemWidth / 2 + CGFloat(selectedIndex) * step
            let currentCenter = clampedCenter(drag?.location ?? selectedCenter, width: width, itemWidth: itemWidth)
            let highlightedTab = tab(at: currentCenter, itemWidth: itemWidth)

            ZStack(alignment: .leading) {
                Capsule()
                    .fill(PisaTheme.brand.opacity(drag == nil ? 0.10 : 0.16))
                    .frame(width: itemWidth, height: itemHeight)
                    .scaleEffect(x: drag == nil || reduceMotion ? 1 : 1.045, y: drag == nil || reduceMotion ? 1 : 1.05)
                    .position(x: currentCenter, y: itemHeight / 2)
                    .animation(spring, value: router.selectedPrimaryTab)
                    .animation(spring, value: drag != nil)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)

                HStack(spacing: spacing) {
                    ForEach(tabs) { tab in
                        let highlighted = highlightedTab == tab
                        VStack(spacing: 2) {
                            PisaIcon(highlighted ? tab.selectedSymbol : tab.symbol, size: 25)
                            Text(tab.title)
                                .font(.caption2.weight(highlighted ? .semibold : .medium))
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                        }
                        .foregroundStyle(highlighted ? PisaTheme.brand : PisaTheme.text)
                        .frame(width: itemWidth, height: itemHeight)
                        .accessibilityElement(children: .ignore)
                        .accessibilityLabel(tab.title)
                        .accessibilityAddTraits(.isButton)
                        .accessibilityAddTraits(router.selectedPrimaryTab == tab ? .isSelected : [])
                        .accessibilityAction { select(tab, resetCurrent: true) }
                    }
                }
            }
            .contentShape(Rectangle())
            .gesture(selectionGesture(itemWidth: itemWidth))
        }
        .frame(height: itemHeight)
        .padding(5)
        .nativeGlassSurface(in: Capsule(), fallbackFill: PisaTheme.canvas.opacity(0.72))
        .accessibilityElement(children: .contain)
    }

    private func selectionGesture(itemWidth: CGFloat) -> some Gesture {
        let holdAndDrag = LongPressGesture(minimumDuration: 0.24, maximumDistance: 12)
            .sequenced(before: DragGesture(minimumDistance: 0, coordinateSpace: .local))
            .updating($drag) { value, state, transaction in
                transaction.animation = nil
                switch value {
                case .first(true), .second(true, nil):
                    state = DragState()
                case .second(true, let movement?):
                    state = DragState(location: movement.location.x)
                default:
                    state = nil
                }
            }
            .onEnded { value in
                guard case .second(true, let movement?) = value else { return }
                select(tab(at: movement.location.x, itemWidth: itemWidth), resetCurrent: false)
            }

        let tap = SpatialTapGesture()
            .onEnded { value in
                select(tab(at: value.location.x, itemWidth: itemWidth), resetCurrent: true)
            }

        // 互斥识别点按与长按拖动；释放长按手势时只提交一次导航选择。
        return holdAndDrag.exclusively(before: tap)
    }

    private func tab(at location: CGFloat, itemWidth: CGFloat) -> AppTab {
        let step = itemWidth + spacing
        let index = Int(((location - itemWidth / 2) / step).rounded())
        return tabs[min(max(0, index), tabs.count - 1)]
    }

    private func clampedCenter(_ location: CGFloat, width: CGFloat, itemWidth: CGFloat) -> CGFloat {
        min(max(location, itemWidth / 2), max(itemWidth / 2, width - itemWidth / 2))
    }

    private func select(_ tab: AppTab, resetCurrent: Bool) {
        if tab != router.selectedTab {
            UISelectionFeedbackGenerator().selectionChanged()
            UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
            router.select(tab)
        } else if resetCurrent {
            router.select(tab)
        }
    }
}
