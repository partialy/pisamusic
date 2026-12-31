import SwiftUI

/// 原生锚点卡片由系统管理玻璃材质，无 Metal 环境统一使用备用背景。
extension View {
    func pisaPopoverSurface(cornerRadius: CGFloat = 28, keepsPopoverInCompact: Bool = false) -> some View {
        background {
            if !GlassRenderingSupport.hasLiquidGlassGPU {
                RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .fill(PisaTheme.mutedSurface)
                    .overlay {
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .strokeBorder(PisaTheme.tertiary.opacity(0.2), lineWidth: 1)
                    }
                    .shadow(color: .black.opacity(0.12), radius: 12, y: 4)
                    .allowsHitTesting(false)
            }
        }
        .presentationCompactAdaptation(keepsPopoverInCompact ? .popover : .automatic)
    }
}
