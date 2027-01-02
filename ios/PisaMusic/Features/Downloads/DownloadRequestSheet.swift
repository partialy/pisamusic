import SwiftUI

struct DownloadRequest: Identifiable {
    let id = UUID()
    let tracks: [TrackSummary]
}

extension EnvironmentValues {
    @Entry var openDownload: ([TrackSummary]) -> Void = { _ in }
}

/// 统一的单曲/批量下载音质选择与预检弹层。
struct DownloadRequestSheet: View {
    let request: DownloadRequest
    var onLogin: (() -> Void)? = nil
    var onRedeem: (() -> Void)? = nil
    @Environment(DownloadManager.self) private var downloads
    @Environment(\.bootstrapStore) private var bootstrapStore
    @Environment(\.dismiss) private var dismiss
    @Environment(\.postMessage) private var postMessage
    @StoredPreference(PreferenceKeys.downloadQuality) private var defaultQuality

    @State private var loading = false
    @State private var submitting = false
    @State private var catalog: SongQualityCatalog?
    @State private var downloadedQualities: Set<String> = []
    @State private var inlineQuota: SongDownloadQuotaPresentation?
    @State private var selectedKey: String?
    @State private var selectedBatchQuality: AudioQualityOption = .lossless
    @State private var errorMessage: String?

    private var isSingle: Bool { request.tracks.count == 1 }
    private var singleTrack: TrackSummary? { isSingle ? request.tracks.first : nil }

    var body: some View {
        Group {
            if let inlineQuota {
                DownloadQuotaSheet(
                    presentation: inlineQuota,
                    onDismiss: {
                        self.inlineQuota = nil
                        dismiss()
                    },
                    onLogin: {
                        self.inlineQuota = nil
                        dismiss()
                        onLogin?()
                    },
                    onRedeem: {
                        self.inlineQuota = nil
                        dismiss()
                        onRedeem?()
                    }
                )
            } else {
                VStack(spacing: 0) {
                    PisaModalHeader(title: isSingle ? "选择下载音质" : "批量下载 (\(request.tracks.count) 首)", onBack: { dismiss() }) {
                        EmptyView()
                    }

                    if let track = singleTrack {
                        singleContent(track)
                    } else {
                        batchContent
                    }
                }
            }
        }
        .background(PisaTheme.canvas)
        .interactiveDismissDisabled(submitting)
        .task {
            selectedBatchQuality = defaultQuality
            if let track = singleTrack {
                downloadedQualities = downloads.downloadedQualities(for: track)
                await loadQualities(for: track)
            }
        }
    }

    @ViewBuilder
    private func singleContent(_ track: TrackSummary) -> some View {
        let downloaded = downloadedQualities
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 12) {
                MusicArtworkView(
                    asset: track.artwork,
                    cornerRadius: 8,
                    remoteURL: track.remoteArtworkURL,
                    reference: track.artworkReference
                )
                .frame(width: 44, height: 44)
                VStack(alignment: .leading, spacing: 3) {
                    Text(track.title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(PisaTheme.text)
                        .lineLimit(1)
                    Text(track.artist)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                }
                Spacer()
            }
            .padding(.horizontal, 18)

            if loading {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("正在查询歌曲音质…")
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                }
                .frame(maxWidth: .infinity, minHeight: 160)
            } else if let errorMessage {
                VStack(spacing: 12) {
                    Text(errorMessage)
                        .font(.subheadline)
                        .foregroundStyle(PisaTheme.secondary)
                    Button("重新查询") {
                        Task { await loadQualities(for: track) }
                    }
                    .buttonStyle(.bordered)
                }
                .frame(maxWidth: .infinity, minHeight: 160)
            } else if let options = catalog?.options, !options.isEmpty {
                if let notice = catalog?.notice, !notice.isEmpty {
                    Text(notice)
                        .font(.caption)
                        .foregroundStyle(PisaTheme.secondary)
                        .padding(.horizontal, 18)
                }
                ScrollView {
                    VStack(spacing: 8) {
                        ForEach(options) { option in
                            let already = downloaded.contains(option.key)
                            let selected = selectedKey == option.key
                            Button {
                                if !already { selectedKey = option.key }
                            } label: {
                                HStack(spacing: 12) {
                                    VStack(alignment: .leading, spacing: 3) {
                                        HStack(spacing: 6) {
                                            Text(option.label)
                                                .font(.subheadline.weight(.semibold))
                                                .foregroundStyle(already ? PisaTheme.tertiary : PisaTheme.text)
                                            if already {
                                                Text("已下载")
                                                    .font(.caption2.weight(.semibold))
                                                    .foregroundStyle(PisaTheme.brand)
                                                    .padding(.horizontal, 6)
                                                    .padding(.vertical, 2)
                                                    .background(PisaTheme.brand.opacity(0.12), in: Capsule())
                                            }
                                        }
                                        if !option.detail.isEmpty {
                                            Text(option.detail)
                                                .font(.caption)
                                                .foregroundStyle(PisaTheme.secondary)
                                        }
                                    }
                                    Spacer()
                                    if selected && !already {
                                        Image(systemName: "checkmark.circle.fill")
                                            .foregroundStyle(PisaTheme.brand)
                                    } else if !already {
                                        Image(systemName: "circle")
                                            .foregroundStyle(PisaTheme.tertiary)
                                    }
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 12)
                                .background(
                                    selected && !already ? PisaTheme.brand.opacity(0.08) : PisaTheme.mutedSurface,
                                    in: RoundedRectangle(cornerRadius: 12)
                                )
                            }
                            .buttonStyle(.plain)
                            .disabled(already || submitting)
                        }
                    }
                    .padding(.horizontal, 18)
                }

                PisaActionButton(title: submitting ? "正在提交…" : "开始下载") {
                    guard let key = selectedKey,
                          let chosen = options.first(where: { $0.key == key }) else { return }
                    Task { await submitSingle(track: track, option: chosen) }
                }
                .disabled(selectedKey == nil || submitting || downloaded.contains(selectedKey ?? ""))
                .padding(.horizontal, 18)
                .padding(.bottom, 16)
            } else {
                ContentUnavailableView("未查询到可下载音质", systemImage: "hifispeaker")
                    .frame(maxWidth: .infinity, minHeight: 160)
            }
        }
    }

    private var batchContent: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text("选择默认下载音质，实际可用档位由服务端按音源自动适配。")
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .padding(.horizontal, 18)

            VStack(spacing: 8) {
                ForEach(AudioQualityOption.allCases) { option in
                    let selected = selectedBatchQuality == option
                    Button { selectedBatchQuality = option } label: {
                        HStack {
                            Text(option.title)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(PisaTheme.text)
                            Spacer()
                            Image(systemName: selected ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(selected ? PisaTheme.brand : PisaTheme.tertiary)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 12)
                        .background(
                            selected ? PisaTheme.brand.opacity(0.08) : PisaTheme.mutedSurface,
                            in: RoundedRectangle(cornerRadius: 12)
                        )
                    }
                    .buttonStyle(.plain)
                    .disabled(submitting)
                }
            }
            .padding(.horizontal, 18)

            Spacer(minLength: 8)

            PisaActionButton(title: submitting ? "正在预检并入队…" : "加入下载队列") {
                Task { await submitBatch() }
            }
            .disabled(submitting)
            .padding(.horizontal, 18)
            .padding(.bottom, 16)
        }
    }

    private func loadQualities(for track: TrackSummary) async {
        loading = true
        errorMessage = nil
        defer { loading = false }
        do {
            let result = try await downloads.qualities(for: track)
            try Task.checkCancellation()
            catalog = result
            let downloaded = downloadedQualities
            if let source = track.syncSource.flatMap(MusicSource.init(rawValue:)) {
                let tiers = bootstrapStore?.configuration?.musicSources?.qualities?[source.rawValue] ?? []
                let preferred = PlaybackQualityRouter.choices(source: source, requested: defaultQuality, catalog: tiers)
                let match = preferred.first { choice in
                    choice.key.map { key in result.options.contains { $0.key == key && !downloaded.contains($0.key) } } == true
                }
                selectedKey = match?.key ?? result.options.first { !downloaded.contains($0.key) }?.key
            } else {
                selectedKey = result.options.first { !downloaded.contains($0.key) }?.key
            }
        } catch is CancellationError {} catch {
            errorMessage = "音质查询失败，请重新点击下载重试"
        }
    }

    private func submitSingle(track: TrackSummary, option: SongQualityOption) async {
        submitting = true
        defer { submitting = false }
        let result = await downloads.prepareAndEnqueue(selections: [(track, option.key, option.label)])
        if let quota = downloads.quotaAlert {
            downloads.quotaAlert = nil
            inlineQuota = quota
            return
        }
        dismiss()
        postMessage(result.message(isSingle: true))
    }

    private func submitBatch() async {
        submitting = true
        defer { submitting = false }
        let config = bootstrapStore?.configuration
        var selections: [(track: TrackSummary, qualityKey: String, qualityLabel: String?)] = []
        var skippedLocal = 0
        var unavailable = 0

        for track in request.tracks {
            if track.isLocalMusic { skippedLocal += 1; continue }
            guard let source = track.syncSource.flatMap(MusicSource.init(rawValue:)),
                  SongDownloadPrecheck.blockedMessage(for: track, bootstrap: config) == nil else {
                unavailable += 1
                continue
            }
            let tiers = config?.musicSources?.qualities?[source.rawValue] ?? []
            let choice = PlaybackQualityRouter.choices(source: source, requested: selectedBatchQuality, catalog: tiers).first
            guard let qualityKey = choice?.key else {
                unavailable += 1
                continue
            }
            let label = tiers.first { $0.key == qualityKey }?.label
            selections.append((track, qualityKey, label))
        }

        let enqueueResult = selections.isEmpty
            ? DownloadEnqueueResult()
            : await downloads.prepareAndEnqueue(selections: selections)

        if let quota = downloads.quotaAlert {
            downloads.quotaAlert = nil
            inlineQuota = quota
            return
        }
        dismiss()
        var parts = ["入队 \(enqueueResult.added) 首"]
        if enqueueResult.skippedExisting > 0 { parts.append("已存在 \(enqueueResult.skippedExisting) 首") }
        if enqueueResult.failed > 0 { parts.append("失败 \(enqueueResult.failed) 首") }
        if skippedLocal > 0 { parts.append("跳过本地 \(skippedLocal) 首") }
        if unavailable > 0 { parts.append("不可用 \(unavailable) 首") }
        postMessage(.init(parts.joined(separator: "，"), tone: enqueueResult.added > 0 ? .success : .info))
    }
}
