package cn.partialy.pm.ui.widget

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.ColorInt
import androidx.annotation.RequiresApi
import kotlin.math.sqrt

/**
 * API 33+ 液态玻璃底盘单 pass AGSL 透镜渲染器（Regular 高透风格）：
 * - 1:1 原生分辨率运行，避免半分辨率放大导致的折射环与高光发虚；
 * - 引力透镜逆幂剖面（边缘压缩镜像环）+ 轻量边缘柔化 + 沿法线三通道物理色散；
 * - Vibrancy 非线性提饱和 + 浅/深色逐像素自适应染色；
 * - 对角双瓣边缘亮线（迎光亮线 + 内辉光，背光内壁反射）并支持重力光源驱动。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object PmBottomNavLens {

    private const val BLUR_DP = 3.2f
    private const val BOTTOM_NAV_BLUR_DP = 1.4f
    private const val FALLOFF = 2.0f
    private const val DISPERSION = 0.10f
    private const val SAT_FACTOR = 1.32f

    fun create(
        width: Float,
        height: Float,
        captureHeight: Float,
        top: Float,
        density: Float,
        isNight: Boolean,
        lightDirX: Float = PmGlassLightController.DEFAULT_X,
        lightDirY: Float = PmGlassLightController.DEFAULT_Y,
        @ColorInt tint: Int = 0,
        cornerRadiusPx: Float = Float.MAX_VALUE,
        useBottomNavMaterial: Boolean = false,
    ): RenderEffect {
        val safeW = width.coerceAtLeast(1f)
        val safeH = height.coerceAtLeast(1f)
        val halfW = safeW * 0.5f
        val halfH = safeH * 0.5f
        val inset = if (useBottomNavMaterial) {
            PmBottomNavGlassShape.CONTOUR_INSET_PX.coerceAtMost(minOf(halfW, halfH) - 0.5f)
        } else {
            0f
        }
        val radius = minOf(cornerRadiusPx, halfW - inset, halfH - inset).coerceAtLeast(1f)
        val bevel = minOf(18f * density, radius * 0.65f).coerceAtLeast(1f)
        val refractDp = if (useBottomNavMaterial) PmBottomNavGlassShape.REFRACTION_DP else 22f
        val refractPx = minOf(refractDp * density, radius * 0.78f).coerceAtLeast(0f)
        val lightLen = sqrt(lightDirX * lightDirX + lightDirY * lightDirY)
        val lx = if (lightLen > 1e-4f) lightDirX / lightLen else PmGlassLightController.DEFAULT_X
        val ly = if (lightLen > 1e-4f) lightDirY / lightLen else PmGlassLightController.DEFAULT_Y

        val shader = RuntimeShader(SOURCE)
        shader.setFloatUniform("viewSize", safeW, safeH)
        shader.setFloatUniform("sampleLo", 0.5f, (top + 0.5f).coerceAtMost(captureHeight - 0.5f))
        shader.setFloatUniform(
            "sampleHi",
            (safeW - 0.5f).coerceAtLeast(0.5f),
            (top + safeH - 0.5f).coerceAtMost(captureHeight - 0.5f),
        )
        shader.setFloatUniform("center", halfW, top + halfH)
        shader.setFloatUniform("halfSize", halfW - inset, halfH - inset)
        shader.setFloatUniform("bottomNavSurface", if (useBottomNavMaterial) 1f else 0f)
        shader.setFloatUniform("radius", radius)
        shader.setFloatUniform("bevel", bevel)
        shader.setFloatUniform("refractPx", refractPx)
        shader.setFloatUniform("falloff", FALLOFF)
        shader.setFloatUniform("dispersion", if (useBottomNavMaterial) PmBottomNavGlassShape.DISPERSION else DISPERSION)
        shader.setFloatUniform("rimSoft", (if (useBottomNavMaterial) 0.9f else 1.2f) * density)
        shader.setFloatUniform("satFactor", if (useBottomNavMaterial) 1.16f else SAT_FACTOR)
        shader.setFloatUniform("density", density.coerceAtLeast(0.5f))
        shader.setFloatUniform("isNight", if (isNight) 1f else 0f)
        shader.setFloatUniform("lightDir", lx, ly)
        shader.setColorUniform("surfaceTint", tint)

        val blurDp = if (useBottomNavMaterial) BOTTOM_NAV_BLUR_DP else BLUR_DP
        val blurPx = (blurDp * density).coerceAtLeast(0.5f)
        return RenderEffect.createChainEffect(
            RenderEffect.createRuntimeShaderEffect(shader, "backdrop"),
            RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP),
        )
    }

    private const val SOURCE = """
        uniform shader backdrop;
        uniform float2 viewSize;
        uniform float2 sampleLo;
        uniform float2 sampleHi;
        uniform float2 center;
        uniform float2 halfSize;
        uniform float bottomNavSurface;
        uniform float radius;
        uniform float bevel;
        uniform float refractPx;
        uniform float falloff;
        uniform float dispersion;
        uniform float rimSoft;
        uniform float satFactor;
        uniform float density;
        uniform float isNight;
        uniform float2 lightDir;
        layout(color) uniform half4 surfaceTint;

        ${PmBottomNavGlassShape.SHADER}

        half4 sampleSafe(float2 pos) {
            return backdrop.eval(clamp(pos, sampleLo, sampleHi));
        }

        half4 main(float2 coord) {
            float2 p = coord - center;
            float d = sdRoundedBox(p, halfSize, radius);
            bool isBottomNav = bottomNavSurface > 0.5;
            float coverage = isBottomNav ? edgeCoverage(d) : 1.0;
            if (coverage <= 0.0) return half4(0.0);

            // 1px 数值梯度求外法线
            float2 n = float2(
                sdRoundedBox(p + float2(1.0, 0.0), halfSize, radius) -
                    sdRoundedBox(p - float2(1.0, 0.0), halfSize, radius),
                sdRoundedBox(p + float2(0.0, 1.0), halfSize, radius) -
                    sdRoundedBox(p - float2(0.0, 1.0), halfSize, radius)
            );
            float nLen = length(n);
            n = (nLen > 0.0001) ? (n / nLen) : float2(0.0, -1.0);
            if (isBottomNav) n = smoothCapsuleNormal(n);

            // 引力透镜逆幂衰减剖面：将折射压在贴边形成锐利细密的压缩环
            float t = clamp(-d / max(bevel, 1.0), 0.0, 1.0);
            float gB = pow(5.0, -falloff);
            float slope = (pow(1.0 + 4.0 * t, -falloff) - gB) / max(1.0 - gB, 0.0001);

            // 向内采样避免边缘读到透明黑
            float2 offset = -n * (slope * refractPx);
            float2 cR = coord + offset * (1.0 - dispersion * slope);
            float2 cG = coord + offset;
            float2 cB = coord + offset * (1.0 + dispersion * slope);

            float3 col;
            if (rimSoft > 0.01 && slope > 0.02) {
                float2 sm = n * (rimSoft * slope);
                col = float3(
                    (float(sampleSafe(cR).r) + float(sampleSafe(cR - sm).r) + float(sampleSafe(cR + sm).r)) / 3.0,
                    (float(sampleSafe(cG).g) + float(sampleSafe(cG - sm).g) + float(sampleSafe(cG + sm).g)) / 3.0,
                    (float(sampleSafe(cB).b) + float(sampleSafe(cB - sm).b) + float(sampleSafe(cB + sm).b)) / 3.0
                );
            } else {
                col = float3(
                    float(sampleSafe(cR).r),
                    float(sampleSafe(cG).g),
                    float(sampleSafe(cB).b)
                );
            }

            // Vibrancy 非线性提饱和：低饱和多提、高饱和少提、极亮像素保护
            float lum = dot(col, float3(0.2126, 0.7152, 0.0722));
            float satNow = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));
            float room = 1.0 - smoothstep(0.20, 0.85, satNow);
            float hl = 1.0 - smoothstep(0.75, 0.98, lum);
            float satAmount = 1.0 + (satFactor - 1.0) * mix(0.30, 1.0, room * hl);
            col = clamp(mix(float3(lum), col, satAmount), float3(0.0), float3(1.0));

            // 逐像素自适应 Regular 染色（浅色保持清透亮白，深色兼顾压暗可读）
            float lumT = dot(col, float3(0.2126, 0.7152, 0.0722));
            float e = smoothstep(0.35, 0.75, lumT);
            if (isNight < 0.5) {
                float3 lightTarget = mix(float3(1.0), float3(0.985, 0.99, 1.0), e);
                float lightAlpha = isBottomNav ? mix(0.12, 0.10, e) : mix(0.18, 0.16, e);
                col = mix(col, lightTarget, lightAlpha);
            } else {
                float3 darkTarget = mix(float3(0.92, 0.95, 1.0), float3(0.08, 0.10, 0.14), e);
                float darkAlpha = isBottomNav ? mix(0.045, 0.18, e) : mix(0.12, 0.22, e);
                col = mix(col, darkTarget, darkAlpha);
            }

            // 对角双瓣边缘亮线（迎光亮线 + 内辉光，背光内壁反射）
            float facing = dot(n, -lightDir);
            float lobeF = pow(max(facing, 0.0), 4.5);
            float lobeB = pow(max(-facing, 0.0), 4.5);

            float hairWidth = max(1.35 * density, 1.2);
            float hair = clamp(1.0 - abs(d + hairWidth * 0.55) / hairWidth, 0.0, 1.0);
            float bandW = clamp(bevel * 0.28, 2.0 * density, 6.0 * density);
            float glowIn = clamp((-d - 0.8 * density) / max(1.6 * density, 1.0), 0.0, 1.0);
            float glow = glowIn * pow(clamp(1.0 - (-d - 2.2 * density) / bandW, 0.0, 1.0), 1.5);

            float spec = isBottomNav
                ? glassEdgeHighlight(d, n, lightDir, density, bevel)
                : hair * 0.62 * (lobeF + lobeB) + glow * 0.12 * lobeF;

            // 亮白底轮廓可读补偿：纯白底上给贴边一圈极细冷灰折射轮廓
            float edgeLum = dot(col, float3(0.2126, 0.7152, 0.0722));
            float bright = smoothstep(0.76, 0.96, edgeLum);
            float rimContour = clamp(1.0 - abs(d + 0.65 * density) / max(1.1 * density, 1.0), 0.0, 1.0);
            float contourDark = rimContour * bright * (0.14 * (1.0 - 0.45 * lobeF));
            col = col * (1.0 - contourDark) + float3(spec * mix(1.0, 0.65, bright));

            col = clamp(col, float3(0.0), float3(1.0));
            return half4(half3(col * coverage), half(coverage));
        }
    """
}
