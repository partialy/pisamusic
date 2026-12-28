import SwiftUI

struct RoamEntryCard: View {
    var minimumHeight: CGFloat = 112
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        NavigationLink(value: AppRoute.roaming) {
            HStack {
                VStack(alignment: .leading, spacing: 6) {
                    Text("随听空间")
                        .font(.headline.weight(.bold))
                        .foregroundStyle(Color(red: 1, green: 0.94, blue: 0.81))
                    Text("挑一张唱片放上唱机")
                        .font(.caption)
                        .foregroundStyle(Color(red: 0.79, green: 0.70, blue: 0.58))
                    Label { Text("进入唱机") } icon: { PisaIcon("play.fill", size: 20) }
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(Color(red: 0.23, green: 0.15, blue: 0.07))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(
                            LinearGradient(colors: [Color(red: 1, green: 0.84, blue: 0.52), Color(red: 0.73, green: 0.48, blue: 0.19)], startPoint: .topLeading, endPoint: .bottomTrailing),
                            in: Capsule()
                        )
                }
                Spacer(minLength: dynamicTypeSize.isAccessibilitySize ? 0 : 116)
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 12)
            .frame(maxWidth: .infinity, minHeight: minimumHeight, alignment: .leading)
            .background {
                ZStack(alignment: .trailing) {
                    LinearGradient(colors: [Color(red: 0.07, green: 0.06, blue: 0.05), Color(red: 0.25, green: 0.16, blue: 0.08)], startPoint: .leading, endPoint: .trailing)
                    TurntableArtwork()
                        .frame(width: 176)
                        .padding(.trailing, 10)
                        .opacity(dynamicTypeSize.isAccessibilitySize ? 0.30 : 1)
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay {
                RoundedRectangle(cornerRadius: 16)
                    .strokeBorder(Color.orange.opacity(0.24), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
    }
}

private struct TurntableArtwork: View {
    private let gold = Color(red: 0.86, green: 0.62, blue: 0.30)

    var body: some View {
        GeometryReader { proxy in
            let height = proxy.size.height
            let disc = min(height * 0.94, 126)
            ZStack(alignment: .trailing) {
                RoundedRectangle(cornerRadius: 12)
                    .fill(LinearGradient(colors: [.black.opacity(0.65), gold.opacity(0.18)], startPoint: .bottomLeading, endPoint: .topTrailing))
                    .overlay {
                        RoundedRectangle(cornerRadius: 12)
                            .strokeBorder(gold.opacity(0.30), lineWidth: 1)
                    }
                    .frame(width: 160, height: height * 0.88)

                ZStack {
                    Circle()
                        .fill(
                            AngularGradient(colors: [.black, gold.opacity(0.28), .black, .black, gold.opacity(0.22), .black], center: .center)
                        )
                        .overlay { Circle().strokeBorder(gold.opacity(0.68), lineWidth: 1.5) }
                    ForEach(0..<13) { ring in
                        Circle()
                            .strokeBorder(gold.opacity(ring.isMultiple(of: 3) ? 0.24 : 0.11), lineWidth: 0.55)
                            .padding(CGFloat(ring) * disc * 0.028 + disc * 0.08)
                    }
                    Circle()
                        .fill(LinearGradient(colors: [gold, Color(red: 0.35, green: 0.18, blue: 0.07)], startPoint: .topLeading, endPoint: .bottomTrailing))
                        .frame(width: disc * 0.31)
                        .overlay {
                            Circle().strokeBorder(gold.opacity(0.75), lineWidth: 1)
                        }
                    Circle()
                        .fill(.black)
                        .frame(width: 5)
                }
                .frame(width: disc, height: disc)
                .padding(.trailing, 27)

                Path { path in
                    let width = proxy.size.width
                    path.move(to: CGPoint(x: width - 14, y: height * 0.20))
                    path.addLine(to: CGPoint(x: width - 17, y: height * 0.62))
                    path.addLine(to: CGPoint(x: width - 44, y: height * 0.79))
                }
                .stroke(gold, style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))

                Circle()
                    .fill(LinearGradient(colors: [gold, .black], startPoint: .topLeading, endPoint: .bottomTrailing))
                    .overlay { Circle().strokeBorder(gold, lineWidth: 1) }
                    .frame(width: 18, height: 18)
                    .position(x: proxy.size.width - 14, y: height * 0.20)
            }
        }
        .accessibilityHidden(true)
    }
}
