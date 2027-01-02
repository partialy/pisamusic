import SwiftUI

/// 曲目列表、卡片、播放器与头像共享同一图片加载入口。
struct ArtworkImage: View {
    let asset: String
    var remoteURL: URL? = nil
    var reference: ArtworkReference? = nil
    var pixelSize: Int = 480
    @State private var image: UIImage?
    @State private var loadedKey: [URL] = []

    var body: some View {
        let candidates = reference?.candidates(size: pixelSize) ?? remoteURL.map { [$0] } ?? []
        Group {
            if let image, loadedKey == candidates { Image(uiImage: image).resizable().scaledToFill() }
            else { Image(asset).resizable().scaledToFill() }
        }
        .task(id: candidates) {
            image = nil; loadedKey = candidates
            guard !candidates.isEmpty else { return }
            let value = await ArtworkLoader.shared.image(candidates: candidates, size: pixelSize, publicArtwork: reference?.permitsPublicCache == true)
            guard !Task.isCancelled else { return }
            image = value
        }
    }
}

struct MusicArtworkView: View {
    let asset: String
    var cornerRadius: CGFloat = 12
    var remoteURL: URL? = nil
    var reference: ArtworkReference? = nil
    @Environment(\.displayScale) private var scale

    var body: some View {
        Color.clear.overlay {
            GeometryReader { proxy in
                let extent = max(proxy.size.width, proxy.size.height) * scale
                let pixels = extent.isFinite ? max(120, Int(min(1024, extent))) : 480
                ArtworkImage(asset: asset, remoteURL: remoteURL, reference: reference, pixelSize: pixels)
                    .frame(width: proxy.size.width, height: proxy.size.height).clipped()
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .accessibilityHidden(true)
    }
}
