import Foundation

/// 1:1 对齐 PM AppleCoverGalleryMath 的 3D 内凹弧面画廊变换数学模型。
enum AppleCoverGalleryMath {
    struct PageTransform {
        let scale: Double
        let rotationYDeg: Double
        let translationXFactor: Double
        let alpha: Double
        let translationZFactor: Double
    }

    static let reflectionGap: CGFloat = 7
    static let galleryReflectionHeightRatio: CGFloat = 0.25

    private static let maxRotationYDeg: Double = 24
    private static let clampedRotationYDeg: Double = 30
    private static let scaleDropPerPage: Double = 0.10
    private static let minScale: Double = 0.82
    private static let alphaDropPerPage: Double = 0.08
    private static let minAlpha: Double = 0.82
    private static let linearPullIn: Double = 0.12
    private static let tuckQuadraticPullIn: Double = 0.06
    private static let farPullInSlope: Double = 0.14

    static func computePageTransform(position: Double) -> PageTransform {
        let clamped = min(2, max(-2, position))
        let absPos = abs(clamped)
        let scale = max(minScale, 1.0 - scaleDropPerPage * absPos)
        let rotationYDeg = min(clampedRotationYDeg, max(-clampedRotationYDeg, -clamped * maxRotationYDeg))

        let unitAbs = min(1.0, absPos)
        let overflowAbs = max(0.0, absPos - 1.0)
        let pullInMag = linearPullIn * unitAbs +
            tuckQuadraticPullIn * unitAbs * unitAbs +
            farPullInSlope * overflowAbs
        let sign: Double = clamped > 0 ? 1 : (clamped < 0 ? -1 : 0)
        let translationXFactor = -sign * pullInMag

        let alpha = max(minAlpha, 1.0 - alphaDropPerPage * absPos)
        let translationZFactor = min(1.0, max(0.0, 1.0 - absPos))

        return PageTransform(
            scale: scale,
            rotationYDeg: rotationYDeg,
            translationXFactor: translationXFactor,
            alpha: alpha,
            translationZFactor: translationZFactor
        )
    }

    static func formatCounterText(currentIndex: Int, totalCount: Int) -> String {
        guard totalCount > 0 else { return "" }
        let displayIndex = min(totalCount, max(1, currentIndex + 1))
        return "\(displayIndex) / \(totalCount)"
    }
}
