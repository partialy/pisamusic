import SwiftUI
import UIKit

private struct QueueTrackItem: Identifiable {
    struct ID: Hashable {
        let trackID: String
        let occurrence: Int
    }

    let id: ID
    let index: Int
    let track: TrackSummary

    static func items(from tracks: [TrackSummary]) -> [Self] {
        var occurrences: [String: Int] = [:]
        return tracks.enumerated().map { index, track in
            let count = occurrences[track.id, default: 0]
            occurrences[track.id] = count + 1
            return Self(id: ID(trackID: track.id, occurrence: count), index: index, track: track)
        }
    }
}

/// 全屏播放页与迷你播放器弹层共用曲目行和拖动排序。
struct PlaybackQueueTrackList: View {
    var isPopover = false

    @Environment(PlaybackStore.self) private var playback
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @ScaledMetric(relativeTo: .subheadline) private var rowHeight: CGFloat = 56
    @State private var positionedQueueID: UUID?
    @State private var scrollPosition = ScrollPosition()
    @State private var scrollOffset: CGFloat = 0
    @State private var reorder: QueueReorderSession?
    @State private var dragInvalidated = false
    @State private var autoScrollTask: Task<Void, Never>?
    @GestureState private var isDragActive = false

    private let handleWidth: CGFloat = 48

    var body: some View {
        let items = QueueTrackItem.items(from: playback.queue)
        if items.isEmpty {
            ContentUnavailableView("播放队列为空", systemImage: "music.note.list")
        } else {
            GeometryReader { proxy in
                let size = proxy.size
                queueContent(items: items, size: size)
                    .onChange(of: size) { _, _ in cancelReorder() }
            }
        }
    }

    private func queueContent(items: [QueueTrackItem], size: CGSize) -> some View {
        ZStack(alignment: .topLeading) {
            ScrollView {
                LazyVStack(spacing: 0) {
                    ForEach(items) { item in
                        let offset = reorder?.offset(for: item.index, rowHeight: rowHeight) ?? 0
                        trackRow(item)
                            .frame(height: rowHeight)
                            .opacity(reorder?.sourceIndex == item.index ? 0 : 1)
                            .accessibilityHidden(reorder?.sourceIndex == item.index)
                            .offset(y: offset)
                            .animation(reduceMotion ? nil : .easeOut(duration: 0.18), value: offset)
                    }
                }
            }
            .scrollIndicators(.hidden)
            .scrollPosition($scrollPosition)
            .accessibilityIdentifier("player.queue.list")
            .onScrollGeometryChange(for: CGFloat.self) {
                max(0, $0.contentOffset.y + $0.contentInsets.top)
            } action: { _, offset in
                scrollOffset = offset
                if let drag = reorder, !drag.isSettling {
                    updateReorder(fingerY: drag.fingerY, viewportHeight: size.height)
                }
            }
            .onScrollGeometryChange(for: Bool.self) {
                $0.containerSize.height > 0 && $0.contentSize.height > $0.containerSize.height
            } action: { _, scrollable in
                guard scrollable, positionedQueueID != playback.queueID else { return }
                positionedQueueID = playback.queueID
                Task { @MainActor in
                    await Task.yield()
                    positionCurrent(viewportHeight: size.height)
                }
            }
            // 手势固定在列表视口上，拖过长列表时原始行可被安全回收。
            .overlay(alignment: .trailing) {
                Color.clear
                    .frame(width: handleWidth)
                    .frame(maxHeight: .infinity)
                    .contentShape(Rectangle())
                    .gesture(reorderGesture(viewportHeight: size.height))
                    .accessibilityHidden(true)
            }

            if let drag = reorder, items.indices.contains(drag.sourceIndex) {
                trackRow(items[drag.sourceIndex], lifted: true)
                    .frame(width: size.width, height: rowHeight)
                    .background {
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .fill(liftedSurface)
                    }
                    .shadow(color: .black.opacity(0.16), radius: 8, y: 3)
                    .position(x: size.width * 0.5, y: drag.centerY)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
        .clipped()
        .task(id: playback.queueID) {
            cancelReorder()
            await Task.yield()
            positionCurrent(viewportHeight: size.height)
        }
        .onChange(of: playback.queue) { _, tracks in
            if let drag = reorder, drag.tracks != tracks { cancelReorder() }
        }
        .onChange(of: isDragActive) { _, active in
            guard !active else { return }
            dragInvalidated = false
            Task { @MainActor in
                await Task.yield()
                if !isDragActive, let drag = reorder, !drag.isSettling { cancelReorder() }
            }
        }
        .onDisappear { cancelReorder() }
    }

    private var liftedSurface: Color {
        if isPopover {
            return Color(uiColor: .secondarySystemBackground).mix(with: .white, by: 0.15)
        } else {
            let palette = CoverColorExtractor.palette(for: playback.currentTrack?.artwork ?? "DefaultTrackCover")
            return palette.base.mix(with: palette.blobs.first ?? palette.base, by: 0.75)
                .mix(with: .black, by: palette.scrimOpacity)
                .mix(with: .white, by: 0.14)
        }
    }

    private func positionCurrent(viewportHeight: CGFloat) {
        guard reorder == nil, playback.queue.indices.contains(playback.currentIndex) else { return }
        let maxOffset = max(0, CGFloat(playback.queue.count) * rowHeight - viewportHeight)
        let offset = (CGFloat(playback.currentIndex) + 0.5) * rowHeight - viewportHeight * 0.5
        scrollPosition.scrollTo(y: min(maxOffset, max(0, offset)))
    }

    private func trackRow(_ item: QueueTrackItem, lifted: Bool = false) -> some View {
        let isCurrent = item.index == playback.currentIndex
        let state = TrackPlaybackState(isCurrent: isCurrent, isPlaying: playback.isPlaying)
        return HStack(spacing: 4) {
            Button {
                guard reorder == nil else { return }
                UIImpactFeedbackGenerator(style: .light).impactOccurred()
                playback.selectTrack(at: item.index)
            } label: {
                HStack(spacing: 11) {
                    TrackPlaybackArtwork(asset: item.track.artwork, cornerRadius: 8, state: state, remoteURL: item.track.remoteArtworkURL, reference: item.track.artworkReference)
                        .frame(width: 46, height: 46)
                    VStack(alignment: .leading, spacing: 4) {
                        Text(item.track.title)
                            .font(.subheadline.weight(isCurrent ? .bold : .medium))
                            .foregroundStyle(state.color(normal: .white))
                            .lineLimit(1)
                        HStack(spacing: 5) {
                            TrackSourceBadge(identity: item.track.sourceBadge, onPlayer: true, isActive: item.track.playable != false)
                            Text(item.track.artist)
                                .font(.caption)
                                .foregroundStyle(state.color(normal: .white.opacity(0.64)))
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 4)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityAddTraits(isCurrent ? .isSelected : [])
            .accessibilityValue(isCurrent ? (playback.isPlaying ? "正在播放" : "已暂停") : "")

            Image(systemName: "line.3.horizontal")
                .font(.system(size: 19, weight: .medium))
                .foregroundStyle(.white.opacity(lifted ? 0.68 : 0.42))
                .frame(width: handleWidth, height: rowHeight)
                .contentShape(Rectangle())
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("调整\(item.track.title)顺序")
                .accessibilityValue("第\(item.index + 1)首")
                .accessibilityIdentifier("player.queue.reorder.\(item.index)")
                .accessibilityAdjustableAction { direction in
                    switch direction {
                    case .increment: moveOne(item.index, by: 1)
                    case .decrement: moveOne(item.index, by: -1)
                    @unknown default: break
                    }
                }
        }
        .padding(.leading, 4)
        .overlay(alignment: .bottom) {
            if !lifted {
                Rectangle()
                    .fill(.white.opacity(0.15))
                    .frame(height: 0.5)
                    .padding(.leading, 61)
                    .padding(.trailing, 12)
            }
        }
    }

    private func reorderGesture(viewportHeight: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 3)
            .updating($isDragActive) { _, active, _ in active = true }
            .onChanged { value in
                guard !dragInvalidated else { return }
                if reorder == nil {
                    let start = value.startLocation.y + scrollOffset
                    guard start >= 0, start < CGFloat(playback.queue.count) * rowHeight else { return }
                    let index = Int(start / rowHeight)
                    reorder = QueueReorderSession(
                        queueID: playback.queueID, tracks: playback.queue, sourceIndex: index,
                        fingerY: value.startLocation.y, scrollOffset: scrollOffset, rowHeight: rowHeight
                    )
                    UIImpactFeedbackGenerator(style: .light).impactOccurred()
                    startAutoScroll(viewportHeight: viewportHeight)
                }
                updateReorder(fingerY: value.location.y, viewportHeight: viewportHeight)
            }
            .onEnded { value in
                updateReorder(fingerY: value.location.y, viewportHeight: viewportHeight)
                finishReorder()
            }
    }

    private func updateReorder(fingerY: CGFloat, viewportHeight: CGFloat) {
        guard var drag = reorder, !drag.isSettling else { return }
        drag.update(fingerY: fingerY, scrollOffset: scrollOffset, rowHeight: rowHeight, viewportHeight: viewportHeight)
        reorder = drag
    }

    private func startAutoScroll(viewportHeight: CGFloat) {
        autoScrollTask?.cancel()
        autoScrollTask = Task { @MainActor in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(16))
                guard !Task.isCancelled, let drag = reorder, !drag.isSettling else { return }
                let delta = drag.scrollDelta(viewportHeight: viewportHeight)
                let maxOffset = max(0, CGFloat(drag.tracks.count) * rowHeight - viewportHeight)
                let next = min(maxOffset, max(0, scrollOffset + delta))
                if abs(next - scrollOffset) > 0.1 { scrollPosition.scrollTo(y: next) }
            }
        }
    }

    private func finishReorder() {
        guard var drag = reorder, !drag.isSettling else { return }
        autoScrollTask?.cancel()
        autoScrollTask = nil
        drag.isSettling = true
        drag.centerY = (CGFloat(drag.targetIndex) + 0.5) * rowHeight - scrollOffset
        let id = drag.id
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.16), completionCriteria: .logicallyComplete) {
            reorder = drag
        } completion: {
            guard reorder?.id == id else { return }
            var transaction = Transaction()
            transaction.disablesAnimations = true
            withTransaction(transaction) {
                reorder = nil
                if drag.queueID == playback.queueID && drag.tracks == playback.queue && drag.targetIndex != drag.sourceIndex {
                    playback.moveQueueTracks(from: IndexSet(integer: drag.sourceIndex), to: drag.destination)
                }
            }
        }
    }

    private func moveOne(_ index: Int, by step: Int) {
        guard reorder == nil, playback.queue.indices.contains(index + step) else { return }
        withAnimation(reduceMotion ? nil : .easeOut(duration: 0.2)) {
            playback.moveQueueTracks(from: IndexSet(integer: index), to: step > 0 ? index + 2 : index - 1)
        }
    }

    private func cancelReorder() {
        if reorder != nil && isDragActive { dragInvalidated = true }
        autoScrollTask?.cancel()
        autoScrollTask = nil
        reorder = nil
    }
}
