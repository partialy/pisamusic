import SwiftUI

/// 当前曲目的真实音质目录，实际生效档位由播放服务响应确认。
struct QualityPickerSheet: View {
    @Environment(PlaybackStore.self) private var playback
    @Environment(\.dismiss) private var dismiss
    @State private var catalog: SongQualityCatalog?
    @State private var error: String?
    @State private var retry = 0

    var body: some View {
        NavigationStack {
            List {
                if let track = playback.currentTrack {
                    Section {
                        VStack(alignment: .leading, spacing: 5) {
                            Text(track.title).font(.headline).lineLimit(1)
                            Text(playback.isSwitchingQuality ? "正在切换音质…" : "当前音质 · \(playback.qualityBadgeText)")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
                if !playback.isNative {
                    Section {
                        ForEach(AudioQualityOption.allCases) { option in
                            qualityRow(title: option.title, detail: option.detail, selected: playback.selectedQuality == option) {
                                playback.selectQuality(option); dismiss()
                            }
                        }
                    }
                } else if let catalog {
                    Section {
                        if let notice = catalog.notice { Text(notice).font(.caption).foregroundStyle(.secondary) }
                        if catalog.canRetry { Button("重新查询") { retry += 1 } }
                        ForEach(catalog.options) { option in
                            qualityRow(title: option.label, detail: option.detail,
                                       selected: playback.effectiveQualityKey == option.key,
                                       requested: playback.requestedQualityKey == option.key) {
                                playback.selectQuality(key: option.key); dismiss()
                            }
                        }
                    }
                } else if let error {
                    Section {
                        Text(error).foregroundStyle(.secondary)
                        Button("重试") { retry += 1 }
                    }
                } else if playback.currentTrack != nil {
                    ProgressView("正在查询歌曲音质…").frame(maxWidth: .infinity, minHeight: 80)
                } else {
                    Text("暂无播放歌曲").foregroundStyle(.secondary)
                }
            }
            .scrollContentBackground(.hidden)
            .navigationTitle("音质选择")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(.hidden, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("完成") { dismiss() } }
            }
            .task(id: "\(playback.qualityQueryID)|\(retry)") { await load() }
        }
    }

    private func qualityRow(title: String, detail: String, selected: Bool, requested: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.body.weight(selected ? .bold : .regular)).foregroundStyle(.primary)
                    Text(selected ? "正在使用" + (detail.isEmpty ? "" : " · " + detail) : (requested ? "已选择 · " + detail : detail))
                        .font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                if selected { PisaIcon("checkmark", size: 22).foregroundStyle(PisaTheme.brand) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private func load() async {
        guard playback.isNative, let track = playback.currentTrack else { return }
        catalog = nil; error = nil
        do {
            let result = try await playback.songQualities(for: track)
            try Task.checkCancellation()
            catalog = result
        } catch is CancellationError {} catch {
            if !Task.isCancelled { self.error = error.localizedDescription }
        }
    }
}
