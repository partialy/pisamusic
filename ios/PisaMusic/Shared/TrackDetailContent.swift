import SwiftUI

struct TrackDetailPresentation: Identifiable {
    let id = UUID()
    let track: TrackSummary
    var contextSource: MusicSourceBadgeIdentity?
}

extension EnvironmentValues {
    @Entry var openTrackDetail: (TrackDetailPresentation) -> Void = { _ in }
}

/// 列表和播放页共用歌曲现有元数据，展示时不另外请求接口。
struct TrackDetailContent: View {
    let track: TrackSummary
    var contextSource: MusicSourceBadgeIdentity? = nil
    @Environment(\.dismiss) private var dismiss

    private var duration: String {
        guard track.duration.isFinite, track.duration > 0, track.duration < Double(Int.max) else { return "未知" }
        let seconds = Int(track.duration)
        return String(format: "%d:%02d", seconds / 60, seconds % 60)
    }

    var body: some View {
        VStack(spacing: 0) {
            PisaModalHeader(title: "歌曲详情", onBack: { dismiss() }) { EmptyView() }
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    HStack(spacing: 14) {
                        MusicArtworkView(asset: track.artwork, cornerRadius: 12, remoteURL: track.remoteArtworkURL, reference: track.artworkReference)
                            .frame(width: 76, height: 76)
                        VStack(alignment: .leading, spacing: 5) {
                            Text(track.title).font(.headline)
                            Text(track.artist.isEmpty ? "未知歌手" : track.artist).font(.subheadline)
                                .foregroundStyle(PisaTheme.secondary)
                        }
                        Spacer(minLength: 0)
                    }
                    LabeledContent("专辑", value: track.album.isEmpty ? "未知专辑" : track.album)
                    LabeledContent("时长", value: duration)
                    if let identity = track.sourceBadge ?? contextSource {
                        LabeledContent("音源") { TrackSourceBadge(identity: identity) }
                    }
                    if let media = track.localMedia {
                        LabeledContent("文件格式", value: media.badge)
                        LabeledContent("文件信息", value: media.detail)
                    } else if !track.qualityLabel.isEmpty {
                        LabeledContent("标记音质", value: track.qualityLabel)
                    }
                }
                .font(.subheadline)
                .foregroundStyle(PisaTheme.text)
                .padding(20)
            }
        }
        .background(PisaTheme.canvas)
    }
}
