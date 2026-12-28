import SwiftUI
#if targetEnvironment(simulator)
import Metal
#endif

private enum GlassRenderingSupport {
    #if targetEnvironment(simulator)
    static let hasLiquidGlassGPU = MTLCreateSystemDefaultDevice() != nil
    #else
    static let hasLiquidGlassGPU = true
    #endif
}

private struct NativeGlassSurface<Surface: InsettableShape>: ViewModifier {
    let shape: Surface
    var interactive: Bool = false
    var tint: Color? = nil

    func body(content: Content) -> some View {
        if GlassRenderingSupport.hasLiquidGlassGPU {
            var glass: Glass = .regular
            if let tint {
                glass = glass.tint(tint)
            }
            if interactive {
                glass = glass.interactive()
            }
            content.glassEffect(glass, in: shape)
        } else {
            // 无 Metal 的虚拟机无法合成液态玻璃，局部使用系统超薄磨砂保证文字可读与透视感。
            content
                .background(.ultraThinMaterial, in: shape)
                .overlay {
                    if let tint {
                        shape.fill(tint.opacity(0.18))
                            .allowsHitTesting(false)
                    }
                }
                .overlay {
                    shape.strokeBorder(.white.opacity(0.18), lineWidth: 0.75)
                        .allowsHitTesting(false)
                }
        }
    }
}

extension View {
    func nativeGlassSurface<Surface: InsettableShape>(
        in shape: Surface,
        interactive: Bool = false,
        tint: Color? = nil
    ) -> some View {
        modifier(NativeGlassSurface(shape: shape, interactive: interactive, tint: tint))
    }
}
