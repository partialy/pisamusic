import SwiftUI

/// iPhone 16e 的逻辑尺寸，用于 iPad 上复现紧凑窗口及安全区。
enum PhoneLayoutPreview {
    static let storageKey = "pisa.phoneLayoutPreview"
    static let size = CGSize(width: 390, height: 844)
    static let safeArea = EdgeInsets(top: 47, leading: 0, bottom: 34, trailing: 0)
}

extension EnvironmentValues {
    @Entry var isPhoneLayoutPreview = false
}

/// 只改变应用内部的视口和布局环境，保留同一个窗口级路由及播放状态。
struct PhoneLayoutPreviewHost<Content: View>: View {
    let enabled: Bool
    let onExit: () -> Void
    @ViewBuilder var content: () -> Content

    var body: some View {
        if enabled {
            VStack(spacing: 12) {
                HStack(spacing: 8) {
                    Text("iPhone 布局预览")
                        .font(.subheadline.weight(.semibold))
                    Text("390 × 844 pt")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(PisaTheme.secondary)
                        .lineLimit(1)
                    Spacer(minLength: 0)
                    Button("退出预览", action: onExit)
                        .font(.subheadline.weight(.medium))
                        .tint(PisaTheme.brand)
                }
                .padding(.horizontal, 8)

                GeometryReader { proxy in
                    let size = PhoneLayoutPreview.size
                    let scale = min(1, max(0, min(proxy.size.width / size.width, proxy.size.height / size.height)))

                    content()
                        .environment(\.horizontalSizeClass, .compact)
                        .environment(\.verticalSizeClass, .regular)
                        .environment(\.isPhoneLayoutPreview, true)
                        .frame(width: size.width, height: size.height)
                        .background(PisaTheme.canvas)
                        .clipShape(RoundedRectangle(cornerRadius: 44, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 44, style: .continuous)
                                .strokeBorder(PisaTheme.text.opacity(0.10), lineWidth: 1)
                                .allowsHitTesting(false)
                        }
                        .scaleEffect(scale)
                        .frame(width: size.width * scale, height: size.height * scale)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .padding(16)
            .foregroundStyle(PisaTheme.text)
            .background { PisaTheme.mutedSurface.ignoresSafeArea() }
        } else {
            content()
        }
    }
}
