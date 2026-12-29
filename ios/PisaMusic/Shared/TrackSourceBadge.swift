import SwiftUI

struct TrackSourceBadge: View {
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: 10, weight: .bold).monospaced())
            .foregroundStyle(PisaTheme.brand)
            .padding(.horizontal, 4)
            .padding(.vertical, 2)
            .background(PisaTheme.brand.opacity(0.10), in: RoundedRectangle(cornerRadius: 3))
    }
}
