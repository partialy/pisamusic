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

    func body(content: Content) -> some View {
        if GlassRenderingSupport.hasLiquidGlassGPU {
            content.glassEffect(.regular, in: shape)
        } else {
            // 无 Metal 的虚拟机无法合成液态玻璃，局部使用系统磨砂保证文字可读。
            content
                .background(.regularMaterial, in: shape)
                .overlay {
                    shape.strokeBorder(.primary.opacity(0.09), lineWidth: 1)
                        .allowsHitTesting(false)
                }
        }
    }
}

extension View {
    func nativeGlassSurface<Surface: InsettableShape>(in shape: Surface) -> some View {
        modifier(NativeGlassSurface(shape: shape))
    }
}
