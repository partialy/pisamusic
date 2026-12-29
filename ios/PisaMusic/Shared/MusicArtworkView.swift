import SwiftUI

struct MusicArtworkView: View {
    let asset: String
    var cornerRadius: CGFloat = 12

    var body: some View {
        Color.clear
            .overlay {
                GeometryReader { proxy in
                    Image(asset)
                        .resizable()
                        .scaledToFill()
                        .frame(width: proxy.size.width, height: proxy.size.height)
                        .clipped()
                }
            }
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
            .accessibilityHidden(true)
    }
}
