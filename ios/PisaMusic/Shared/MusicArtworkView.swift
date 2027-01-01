import SwiftUI

struct MusicArtworkView: View {
    let asset: String
    var cornerRadius: CGFloat = 12
    var remoteURL: URL? = nil

    var body: some View {
        Color.clear
            .overlay {
                GeometryReader { proxy in
                    Group {
                        if let remoteURL {
                            AsyncImage(url: remoteURL) { phase in
                                if let image = phase.image { image.resizable().scaledToFill() }
                                else { Image(asset).resizable().scaledToFill() }
                            }
                        } else {
                            Image(asset).resizable().scaledToFill()
                        }
                    }
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped()
                }
            }
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .accessibilityHidden(true)
    }
}
