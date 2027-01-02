import SwiftUI

struct LocalCloudCapacity: View {
    let provider: ThirdPartyProvider
    let count: Int
    let upload: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    // 模拟歌曲按平均 32 MB 计算占用量。
    private var used: Double { Double(count) * 32 / 1024 }
    private var total: Double { provider == .kg ? 20 : 10 }
    private var color: Color { TrackSourcePalette.resolve(provider.musicSource, scheme: colorScheme, onPlayer: false).text }

    var body: some View {
        HStack(spacing: 14) {
            ZStack {
                Circle().stroke(color.opacity(0.13), lineWidth: 5)
                Circle().trim(from: 0, to: min(1, used / total))
                    .stroke(color, style: StrokeStyle(lineWidth: 5, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                Text(used / total, format: .percent.precision(.fractionLength(0)))
                    .font(.caption.weight(.bold))
                    .foregroundStyle(PisaTheme.text)
            }
            .frame(width: 52, height: 52)
            VStack(alignment: .leading, spacing: 7) {
                Text("\(count) 首歌曲")
                    .font(.headline)
                    .foregroundStyle(PisaTheme.text)
                Text("\(used, specifier: "%.1f") GB / \(Int(total)) GB")
                    .font(.caption)
                    .foregroundStyle(PisaTheme.secondary)
                    .monospacedDigit()
            }
            Spacer(minLength: 6)
            Button(action: upload) {
                Label { Text("上传") } icon: { PisaIcon("icloud.and.arrow.up", size: 18) }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.white)
                    .padding(.horizontal, 14)
                    .frame(minHeight: 36)
                    .background(PisaTheme.brand, in: Capsule())
            }
            .buttonStyle(PressScaleButtonStyle())
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 10)
    }
}

struct LocalMusicSelectionSheet: View {
    let title: String
    let subtitle: String
    let tracks: [TrackSummary]
    let actionTitle: String
    let onConfirm: ([TrackSummary]) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var selected = Set<String>()

    var body: some View {
        VStack(spacing: 10) {
            PisaModalHeader(title: title, onBack: { dismiss() }) {
                Button(selected.count == tracks.count ? "取消全选" : "全选") {
                    selected = selected.count == tracks.count ? [] : Set(tracks.map(\.id))
                }
                .disabled(tracks.isEmpty)
                .tint(PisaTheme.brand)
            }
            Text(subtitle)
                .font(.caption)
                .foregroundStyle(PisaTheme.secondary)
                .padding(.horizontal, 18)
            ScrollView {
                LazyVStack(spacing: 0) {
                    if tracks.isEmpty {
                        ContentUnavailableView("暂无可选歌曲", systemImage: "music.note")
                            .padding(.vertical, 28)
                    }
                    ForEach(tracks) { track in
                        CompactTrackRow(track: track, queue: tracks, selection: Binding(
                            get: { selected.contains(track.id) },
                            set: { if $0 { selected.insert(track.id) } else { selected.remove(track.id) } }
                        ))
                    }
                }
                .padding(.horizontal, 18)
            }
            PisaActionButton(title: "\(actionTitle) (\(selected.count))") {
                onConfirm(tracks.filter { selected.contains($0.id) })
                dismiss()
            }
            .disabled(selected.isEmpty)
            .padding(.horizontal, 18)
            .padding(.bottom, 14)
        }
        .background(PisaTheme.canvas)
    }
}

struct LocalCloudUploadHistory: View {
    let provider: ThirdPartyProvider
    let tracks: [TrackSummary]
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 8) {
            PisaModalHeader(title: "\(provider.title) 上传队列", onBack: { dismiss() }) { EmptyView() }
            Text("已完成 (\(tracks.count))")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(PisaTheme.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 18)
            ScrollView {
                LazyVStack(spacing: 10) {
                    if tracks.isEmpty {
                        ContentUnavailableView("暂无上传记录", systemImage: "icloud.and.arrow.up")
                            .padding(.vertical, 24)
                    }
                    ForEach(tracks) { track in
                        HStack(spacing: 12) {
                            MusicArtworkView(asset: track.artwork, cornerRadius: 7)
                                .frame(width: 44, height: 44)
                            VStack(alignment: .leading, spacing: 5) {
                                Text(track.title).font(.subheadline.weight(.medium))
                                Text(track.artist).font(.caption).foregroundStyle(PisaTheme.secondary)
                            }
                            Spacer()
                            Label("模拟完成", systemImage: "checkmark.circle.fill")
                                .font(.caption)
                                .foregroundStyle(FeatureTone.emerald.accent)
                        }
                    }
                }
                .padding(18)
            }
        }
        .background(PisaTheme.canvas)
    }
}
