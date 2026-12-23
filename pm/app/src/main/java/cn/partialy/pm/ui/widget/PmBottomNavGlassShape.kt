package cn.partialy.pm.ui.widget

internal object PmBottomNavGlassShape {
    // 让着色器的覆盖带完整落在卡片轮廓内，外层裁切只约束卡片内容和降级底色。
    const val CONTOUR_INSET_PX = 1.5f
    const val REFRACTION_DP = 16f
    const val DISPERSION = 0.065f

    const val SHADER = """
        float sdRoundedBox(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
        }

        float edgeCoverage(float d) {
            return clamp(0.5 - d / 1.5, 0.0, 1.0);
        }

        float2 smoothCapsuleNormal(float2 normal) {
            // 在直边与圆弧相切处渐入横向分量，减弱折射和高光的折痕。
            float cap = smoothstep(0.0, 0.18, abs(normal.x));
            return normalize(float2(normal.x * cap, normal.y));
        }

        float glassEdgeHighlight(float d, float2 normal, float2 lightDir, float density, float bevel) {
            float facing = dot(normal, -lightDir);
            float facingLight = pow(max(facing, 0.0), 4.5);
            float backLight = pow(max(-facing, 0.0), 4.5);
            float width = max(0.95 * density, 1.2);
            float hair = clamp(1.0 - abs(d + width * 0.55) / width, 0.0, 1.0);
            float band = clamp(bevel * 0.28, 2.0 * density, 6.0 * density);
            float glow = clamp((-d - 0.8 * density) / max(1.6 * density, 1.0), 0.0, 1.0)
                * pow(clamp(1.0 - (-d - 2.2 * density) / band, 0.0, 1.0), 1.5);
            return hair * (0.05 + 0.30 * facingLight + 0.20 * backLight) + glow * 0.055 * facingLight;
        }
    """
}
