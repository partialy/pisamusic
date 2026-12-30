import SwiftUI

enum PlaybackQueueTab: String, CaseIterable, Identifiable {
    case queue = "队列"
    case history = "历史"

    var id: Self { self }
}

/// 播放页内嵌队列容器，横屏与竖屏共用同一个原生分段入口。
struct PlaybackQueuePanel: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(PlayerPresentationCoordinator.self) private var presentation
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Binding var selection: PlaybackQueueTab
    var isPopover = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .top, spacing: 12) {
                    heading
                    Spacer(minLength: 0)
                    segment
                }
                VStack(alignment: .leading, spacing: 10) {
                    heading
                    segment
                }
            }

            ZStack(alignment: .top) {
                if selection == .queue {
                    PlaybackQueueTrackList(isPopover: isPopover)
                        .transition(panelTransition(offset: -18))
                } else {
                    PlaybackQueueHistoryList { entry in
                        playback.restoreQueueHistory(id: entry.id)
                        selection = .queue
                    }
                    .transition(panelTransition(offset: 18))
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .clipped()
            .onGeometryChange(for: CGRect.self) {
                $0.frame(in: .named(PlayerPresentationHostCoordinateSpace.name))
            } action: { rect in
                if presentation.isActive && presentation.isQueuePanelPresented {
                    presentation.queueInteractionFrame = rect
                }
            }
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.24), value: selection)
        }
        .padding(.horizontal, 18)
        .padding(.top, 4)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .foregroundStyle(.white)
        .accessibilityIdentifier("player.queue.panel")
    }

    private func panelTransition(offset: CGFloat) -> AnyTransition {
        .offset(x: offset, y: 0).combined(with: .opacity)
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: 5) {
            Text("播放队列")
                .font(.title2.bold())
                .accessibilityAddTraits(.isHeader)
            Text(selection == .queue ? "\(playback.queue.count) 首" : "\(playback.queueHistory.count) 个队列")
                .font(.subheadline)
                .foregroundStyle(.white.opacity(0.65))
                .contentTransition(.numericText())
        }
        .fixedSize(horizontal: true, vertical: false)
    }

    private var segment: some View {
        Picker("播放队列分类", selection: $selection) {
            ForEach(PlaybackQueueTab.allCases) { tab in
                Text(tab.rawValue).tag(tab)
            }
        }
        .pickerStyle(.segmented)
        .frame(width: 154)
        .accessibilityIdentifier("player.queue.segment")
    }
}
