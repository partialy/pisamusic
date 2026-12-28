import SwiftUI

/// 底部两个原生液态玻璃岛，滚动内容透过系统玻璃呈现。
struct FloatingBottomDock: View {
    @Binding var selection: AppTab

    var body: some View {
        GlassEffectContainer(spacing: 0) {
            VStack(spacing: 8) {
                FloatingMiniPlayerCard()

                HStack(spacing: 4) {
                    ForEach(AppTab.allCases) { tab in
                        tabButton(tab)
                    }
                }
                .padding(4)
                .nativeGlassSurface(in: Capsule())
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 6)
        .padding(.bottom, 4)
        .frame(maxWidth: 460)
        .frame(maxWidth: .infinity)
    }

    private func tabButton(_ tab: AppTab) -> some View {
        let selected = tab == selection

        return Button {
            selection = tab
        } label: {
            VStack(spacing: 3) {
                Image(systemName: selected ? tab.selectedSymbol : tab.symbol)
                    .font(.system(size: 21, weight: .medium))
                Text(tab.title)
                    .font(.caption2.weight(selected ? .semibold : .regular))
            }
            .foregroundStyle(selected ? PisaTheme.brand : PisaTheme.text)
            .frame(maxWidth: .infinity, minHeight: 48)
            .background(selected ? PisaTheme.brand.opacity(0.11) : Color.clear, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(tab.title)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

#if DEBUG
#Preview("底部导航 · 播放中", traits: .sizeThatFitsLayout) {
    @Previewable @State var selection: AppTab = .home

    FloatingBottomDock(selection: $selection)
        .environment(PlaybackStore.mock())
        .environment(PlayerPresentationCoordinator())
        .background { AmbientBackdrop() }
        .frame(width: 402)
}
#endif
