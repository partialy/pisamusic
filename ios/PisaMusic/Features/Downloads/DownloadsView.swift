import SwiftUI

private enum DownloadsTab: String, CaseIterable, Identifiable {
    case active = "下载中"
    case completed = "已下载"
    var id: Self { self }
}

/// 下载管理页面（对齐 Android `DownloadManagementActivity`）。
struct DownloadsView: View {
    var onClose: (() -> Void)?
    @Environment(DownloadManager.self) private var downloads
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.openAddTracks) private var openAddTracks
    @Environment(\.postMessage) private var postMessage
    @State private var tab: DownloadsTab = .active
    @State private var query = ""
    @State private var offset: CGFloat = 0
    @State private var deleteDialog: PisaDialog?

    private var activeRecords: [DownloadTaskRecord] {
        downloads.activeTasks
    }

    private var completedRecords: [DownloadTaskRecord] {
        let term = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let list = downloads.completedTasks
        guard !term.isEmpty else { return list }
        return list.filter {
            $0.title.localizedCaseInsensitiveContains(term)
                || $0.artist.localizedCaseInsensitiveContains(term)
                || $0.album.localizedCaseInsensitiveContains(term)
        }
    }

    var body: some View {
        VStack(spacing: 0) {
            SectionTabs(items: DownloadsTab.allCases, selection: $tab)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .frame(maxWidth: 680)

            PisaDetailScroll(maximumTrackedOffset: 88, onOffsetChange: { offset = $0 }) {
                if tab == .active {
                    activeSection
                } else {
                    completedSection
                }
            }
            .frame(maxWidth: 680)
        }
        .background(PisaTheme.canvas)
        .foregroundStyle(PisaTheme.text)
        .pisaDetailNavigation(title: "下载管理", chrome: .scrolling(offset: offset), onClose: onClose) {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    Task { await downloads.fetchCurrentQuota() }
                } label: {
                    Image(systemName: "chart.bar.doc.horizontal")
                }
                .accessibilityLabel("查看下载配额")

                Menu {
                    if tab == .active {
                        Button { downloads.pauseAll() } label: { Label("全部暂停", systemImage: "pause.fill") }
                        Button { downloads.resumeAll() } label: { Label("全部继续", systemImage: "play.fill") }
                        Button(role: .destructive) { downloads.clearFinishedFailures() } label: {
                            Label("清理失败与已取消", systemImage: "trash")
                        }
                    } else {
                        Button {
                            let tracks = completedRecords.map(\.toTrackSummary)
                            if let first = tracks.first {
                                playback.play(first, queue: tracks, queueTitle: "下载管理")
                            }
                        } label: {
                            Label("播放全部", systemImage: "play.fill")
                        }
                        .disabled(completedRecords.isEmpty)
                    }
                } label: {
                    PisaIcon("ellipsis")
                }
                .accessibilityLabel("下载管理菜单")
            }
        }
        .pisaDialog($deleteDialog)
        .task { await downloads.restore() }
    }

    @ViewBuilder
    private var activeSection: some View {
        if activeRecords.isEmpty {
            ContentUnavailableView(
                "暂无下载任务",
                systemImage: "arrow.down.circle",
                description: Text("在歌曲菜单点击“下载”即可加入队列")
            )
            .padding(.top, 72)
        } else {
            LazyVStack(spacing: 10) {
                ForEach(activeRecords) { record in
                    activeRow(record)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
    }

    private func activeRow(_ record: DownloadTaskRecord) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 12) {
                MusicArtworkView(
                    asset: "DefaultTrackCover",
                    cornerRadius: 8,
                    remoteURL: record.coverURL.flatMap(URL.init(string:))
                )
                .frame(width: 44, height: 44)

                VStack(alignment: .leading, spacing: 3) {
                    Text(record.title)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    HStack(spacing: 6) {
                        TrackSourceBadge(identity: .init(serviceKey: record.source, legacyTag: nil))
                        Text(record.effectiveQualityBadge)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(PisaTheme.secondary)
                            .padding(.horizontal, 5)
                            .padding(.vertical, 1)
                            .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 4))
                        Text(record.artist)
                            .font(.caption)
                            .foregroundStyle(PisaTheme.secondary)
                            .lineLimit(1)
                    }
                }
                Spacer(minLength: 4)

                if record.status.canPause {
                    Button { downloads.pause(taskID: record.id) } label: {
                        Image(systemName: "pause.circle")
                            .font(.title3)
                            .foregroundStyle(PisaTheme.brand)
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("暂停")
                } else if record.status == .paused || record.status == .failed || record.status == .cancelled {
                    Button { downloads.resume(taskID: record.id) } label: {
                        Image(systemName: record.status == .failed ? "arrow.clockwise.circle" : "play.circle")
                            .font(.title3)
                            .foregroundStyle(PisaTheme.brand)
                            .frame(width: 36, height: 36)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(record.status == .failed ? "重试" : "继续")
                }

                Button {
                    downloads.remove(taskID: record.id, deleteFile: true)
                } label: {
                    Image(systemName: "xmark.circle")
                        .font(.title3)
                        .foregroundStyle(PisaTheme.tertiary)
                        .frame(width: 36, height: 36)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("删除任务")
            }

            if record.status == .downloading || record.status == .processing || record.status == .paused {
                ProgressView(value: record.progress)
                    .tint(record.status == .paused ? PisaTheme.tertiary : PisaTheme.brand)
            }

            HStack {
                Text(statusDetail(record))
                    .font(.caption)
                    .foregroundStyle(record.status == .failed ? .red : PisaTheme.secondary)
                    .lineLimit(1)
                Spacer()
                if record.totalBytes > 0 {
                    Text("\(formatBytes(record.downloadedBytes)) / \(formatBytes(record.totalBytes))")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(PisaTheme.secondary)
                } else if record.downloadedBytes > 0 {
                    Text(formatBytes(record.downloadedBytes))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(PisaTheme.secondary)
                }
            }
        }
        .padding(12)
        .background(PisaTheme.mutedSurface.opacity(0.65), in: RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder
    private var completedSection: some View {
        let records = completedRecords
        let tracks = records.map(\.toTrackSummary)
        VStack(spacing: 8) {
            if !downloads.completedTasks.isEmpty {
                HStack(spacing: 8) {
                    PisaIcon("magnifyingglass", size: 18)
                        .foregroundStyle(PisaTheme.secondary)
                    TextField("搜索已下载歌曲", text: $query)
                        .font(.subheadline)
                    if !query.isEmpty {
                        Button { query = "" } label: {
                            PisaIcon("xmark.circle.fill", size: 18)
                                .foregroundStyle(PisaTheme.secondary)
                        }
                    }
                }
                .padding(.horizontal, 10)
                .frame(minHeight: 38)
                .background(PisaTheme.mutedSurface, in: RoundedRectangle(cornerRadius: 10))
                .padding(.horizontal, 16)
            }

            if records.isEmpty {
                ContentUnavailableView(
                    query.isEmpty ? "暂无已下载歌曲" : "未找到匹配歌曲",
                    systemImage: "music.note",
                    description: Text(query.isEmpty ? "下载完成后会自动关联到本地曲库并支持离线播放" : "试试其他关键词")
                )
                .padding(.top, 72)
            } else {
                LazyVStack(spacing: 0) {
                    ForEach(Array(zip(records.indices, records)), id: \.1.id) { index, record in
                        let track = tracks[index]
                        CompactTrackRow(
                            track: track,
                            queue: tracks,
                            queueTitle: "下载管理",
                            extraMenuActions: [
                                TrackMenuExtraAction(id: "delete-download", title: "删除下载及文件", symbol: "trash", role: .destructive) {
                                    deleteDialog = .init(
                                        title: "删除下载",
                                        message: "将移除「\(record.title)」的下载记录和本地音频文件？",
                                        confirmTitle: "删除",
                                        destructive: true
                                    ) {
                                        downloads.remove(taskID: record.id, deleteFile: true)
                                        postMessage(.init("已删除下载文件", tone: .info))
                                    }
                                }
                            ]
                        )
                        .padding(.horizontal, 16)
                    }
                }
            }
        }
    }

    private func statusDetail(_ record: DownloadTaskRecord) -> String {
        if record.status == .failed, let err = record.errorMessage, !err.isEmpty { return err }
        if record.status == .paused, let reason = record.pauseReason, !reason.isEmpty { return reason }
        return record.status.displayTitle
    }

    private func formatBytes(_ value: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: value, countStyle: .file)
    }
}
