package cn.partialy.pm.ui.dev

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.widget.TextView
import cn.partialy.pm.R
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmSwitch
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowBannerView
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowIndicatorStyle
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowItem
import cn.partialy.pm.ui.widget.coverflow.PmCoverFlowShape
import java.util.Locale

/**
 * 开发者调试页专用：绑定通用 `PmCoverFlowBannerView` 交互调试台与 4 组 XML 预设形态。
 * 示例图片使用离线自绘 Bitmap，避免依赖网络外链。
 */
internal class CoverFlowPreviewController(
    private val activity: Activity,
    root: View,
) {
    private val labBanner: PmCoverFlowBannerView = root.findViewById(R.id.devCoverFlowLab)
    private val statusText: TextView = root.findViewById(R.id.devCoverFlowStatus)
    private val swipeDiagText: TextView = root.findViewById(R.id.devCoverFlowSwipeDiag)

    private val shapeSeg: PmSegmentedControl = root.findViewById(R.id.devCoverFlowShapeSeg)
    private val radiusSeg: PmSegmentedControl = root.findViewById(R.id.devCoverFlowRadiusSeg)
    private val loopSeg: PmSegmentedControl = root.findViewById(R.id.devCoverFlowLoopSeg)
    private val intervalSeg: PmSegmentedControl = root.findViewById(R.id.devCoverFlowIntervalSeg)
    private val countSeg: PmSegmentedControl = root.findViewById(R.id.devCoverFlowCountSeg)
    private val indicatorStyleSeg: PmSegmentedControl = root.findViewById(R.id.devCoverFlowIndicatorStyleSeg)

    private val switchCd: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchCd)
    private val switchAuto: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchAuto)
    private val switchReflection: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchReflection)
    private val switchIndicator: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchIndicator)
    private val switchGlow: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchGlow)
    private val switchHaptic: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchHaptic)
    private val switchLongPressHaptic: PmSwitch = root.findViewById(R.id.devCoverFlowSwitchLongPressHaptic)

    private val presetDefault: PmCoverFlowBannerView = root.findViewById(R.id.devCoverFlowPresetDefault)
    private val presetRect: PmCoverFlowBannerView = root.findViewById(R.id.devCoverFlowPresetRect)
    private val presetCd: PmCoverFlowBannerView = root.findViewById(R.id.devCoverFlowPresetCd)
    private val presetPlainCircle: PmCoverFlowBannerView = root.findViewById(R.id.devCoverFlowPresetPlainCircle)

    private val sampleBitmaps = ArrayList<Bitmap>(SAMPLE_SPECS.size)
    private val allBanners = listOf(labBanner, presetDefault, presetRect, presetCd, presetPlainCircle)
    private var labItemCount = SAMPLE_SPECS.size

    fun bind() {
        val baseItems = buildSampleItems(SAMPLE_SPECS.size)
        allBanners.forEach { banner ->
            banner.setItems(baseItems, resetPosition = true)
            banner.onItemClick = { index, item ->
                PmMessage.info(activity, "单击第 ${index + 1} 张：${item.title.orEmpty()}")
            }
        }

        labBanner.onItemDoubleClick = { index, item ->
            PmMessage.info(activity, "双击第 ${index + 1} 张：${item.title.orEmpty()}")
        }
        labBanner.onItemLongClick = { index, item ->
            PmMessage.info(activity, "长按第 ${index + 1} 张：${item.title.orEmpty()}")
        }

        labBanner.onActiveIndexChanged = { index, item, stoppedAtEnd ->
            val endTag = if (stoppedAtEnd) " · 已到末尾" else ""
            statusText.text = "当前：${index + 1} / $labItemCount · ${item.title.orEmpty()}$endTag"
        }
        labBanner.onFlingPlanned = { plan ->
            val mode = if (plan.isFling) "快滑多张" else "常规单张"
            swipeDiagText.text = String.format(
                Locale.US,
                "%s | 规划 %d 张 | 时长 %dms\n均速 %.0f | 峰值 %.0f | 离手 %.0f dp/s",
                mode,
                plan.steps,
                plan.durationMs,
                plan.avgVelDpPerSec,
                plan.peakVelDpPerSec,
                plan.releaseVelDpPerSec,
            )
        }

        setupSegmentedControls()
        setupSwitches()
    }

    fun release() {
        allBanners.forEach { it.release() }
        sampleBitmaps.forEach { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        sampleBitmaps.clear()
    }

    private fun setupSegmentedControls() {
        shapeSeg.setStyle(PmSegmentStyle.Standard)
        shapeSeg.submitItems(
            listOf(
                PmSegmentItem("square", "方形"),
                PmSegmentItem("rect", "长方形"),
                PmSegmentItem("circle", "圆形"),
            ),
            selectedId = "square",
            animate = false,
        )
        shapeSeg.onItemSelected = { item ->
            val shape = when (item.id) {
                "rect" -> PmCoverFlowShape.RECTANGLE
                "circle" -> PmCoverFlowShape.CIRCLE
                else -> PmCoverFlowShape.SQUARE
            }
            labBanner.setShape(shape)
        }

        radiusSeg.setStyle(PmSegmentStyle.Standard)
        radiusSeg.submitItems(
            listOf(
                PmSegmentItem("12", "12dp"),
                PmSegmentItem("18", "18dp"),
                PmSegmentItem("26", "26dp"),
            ),
            selectedId = "18",
            animate = false,
        )
        radiusSeg.onItemSelected = { item ->
            labBanner.setCornerRadiusDp(item.id.toFloatOrNull() ?: 18f)
        }

        loopSeg.setStyle(PmSegmentStyle.Standard)
        loopSeg.submitItems(
            listOf(
                PmSegmentItem("loop", "无限循环"),
                PmSegmentItem("finite", "到尾停止"),
            ),
            selectedId = "loop",
            animate = false,
        )
        loopSeg.onItemSelected = { item ->
            labBanner.setLoopEnabled(item.id == "loop")
        }

        intervalSeg.setStyle(PmSegmentStyle.Standard)
        intervalSeg.submitItems(
            listOf(
                PmSegmentItem("2000", "2秒"),
                PmSegmentItem("5000", "5秒"),
            ),
            selectedId = "5000",
            animate = false,
        )
        intervalSeg.onItemSelected = { item ->
            labBanner.setAutoScrollIntervalMs(item.id.toLongOrNull() ?: 5_000L)
        }

        countSeg.setStyle(PmSegmentStyle.Standard)
        countSeg.submitItems(
            listOf(
                PmSegmentItem("10", "10张"),
                PmSegmentItem("30", "30张"),
                PmSegmentItem("100", "100张"),
            ),
            selectedId = "10",
            animate = false,
        )
        countSeg.onItemSelected = { item ->
            val count = item.id.toIntOrNull() ?: SAMPLE_SPECS.size
            labItemCount = count
            labBanner.setItems(buildSampleItems(count), resetPosition = true)
        }

        indicatorStyleSeg.setStyle(PmSegmentStyle.Standard)
        indicatorStyleSeg.submitItems(
            listOf(
                PmSegmentItem("dots", "圆点"),
                PmSegmentItem("number", "数字"),
            ),
            selectedId = "dots",
            animate = false,
        )
        indicatorStyleSeg.onItemSelected = { item ->
            val style = if (item.id == "number") {
                PmCoverFlowIndicatorStyle.NUMBER
            } else {
                PmCoverFlowIndicatorStyle.DOTS
            }
            labBanner.setIndicatorStyle(style)
        }
    }

    private fun setupSwitches() {
        switchCd.setOnCheckedChangeListener { _, isChecked -> labBanner.setCdMode(isChecked) }
        switchAuto.setOnCheckedChangeListener { _, isChecked -> labBanner.setAutoScrollEnabled(isChecked) }
        switchReflection.setOnCheckedChangeListener { _, isChecked -> labBanner.setReflectionEnabled(isChecked) }
        switchIndicator.setOnCheckedChangeListener { _, isChecked -> labBanner.setIndicatorVisible(isChecked) }
        switchGlow.setOnCheckedChangeListener { _, isChecked -> labBanner.setAmbientGlowVisible(isChecked) }
        switchHaptic.setOnCheckedChangeListener { _, isChecked -> labBanner.setSwitchHapticEnabled(isChecked) }
        switchLongPressHaptic.setOnCheckedChangeListener { _, isChecked -> labBanner.setLongPressHapticEnabled(isChecked) }
    }

    private fun buildSampleItems(count: Int): List<PmCoverFlowItem> {
        if (sampleBitmaps.isEmpty()) {
            SAMPLE_SPECS.forEachIndexed { idx, spec ->
                sampleBitmaps.add(createArtworkBitmap(idx, spec))
            }
        }
        val baseSize = SAMPLE_SPECS.size
        return List(count.coerceAtLeast(1)) { idx ->
            val specIdx = idx % baseSize
            val spec = SAMPLE_SPECS[specIdx]
            val title = if (count > baseSize) "${spec.title} #${idx + 1}" else spec.title
            PmCoverFlowItem(
                id = "sample_$idx",
                imageModel = sampleBitmaps[specIdx],
                title = title,
                contentDescription = title,
                // 奇数索引留空 accentColor，验证组件内部 CoverFlowPaletteExtractor 自动取色
                accentColor = if (idx % 2 == 0) spec.accentColor else null,
            )
        }
    }

    private fun createArtworkBitmap(index: Int, spec: ArtworkSpec): Bitmap {
        val size = 360
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 背景渐变
        paint.shader = LinearGradient(
            0f,
            0f,
            size.toFloat(),
            size.toFloat(),
            intArrayOf(spec.bgStart, spec.bgMid, spec.bgEnd),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)

        // 主光晕
        val sunX = size * (0.34f + (index % 3) * 0.16f)
        val sunY = size * (0.30f + (index % 2) * 0.10f)
        paint.shader = RadialGradient(
            sunX,
            sunY,
            size * 0.52f,
            intArrayOf(
                Color.argb(215, Color.red(spec.accentColor), Color.green(spec.accentColor), Color.blue(spec.accentColor)),
                Color.argb(0, Color.red(spec.accentColor), Color.green(spec.accentColor), Color.blue(spec.accentColor)),
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null

        // 几何层次装饰
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = Color.argb(66, 255, 255, 255)
        canvas.drawCircle(sunX, sunY, 56f + (index % 3) * 14f, paint)
        canvas.drawCircle(sunX, sunY, 92f + (index % 2) * 18f, paint)

        paint.style = Paint.Style.FILL
        paint.color = Color.argb(210, 255, 250, 238)
        canvas.drawCircle(sunX, sunY, 32f, paint)

        // 山丘/波浪前景剪影
        val wave = Path().apply {
            moveTo(0f, size * 0.72f)
            quadTo(size * 0.28f, size * (0.54f + (index % 3) * 0.04f), size * 0.58f, size * 0.68f)
            quadTo(size * 0.82f, size * 0.78f, size.toFloat(), size * 0.62f)
            lineTo(size.toFloat(), size.toFloat())
            lineTo(0f, size.toFloat())
            close()
        }
        paint.color = Color.argb(180, 10, 12, 20)
        canvas.drawPath(wave, paint)

        val frontWave = Path().apply {
            moveTo(0f, size * 0.84f)
            quadTo(size * 0.36f, size * 0.72f, size * 0.70f, size * 0.82f)
            quadTo(size * 0.88f, size * 0.86f, size.toFloat(), size * 0.78f)
            lineTo(size.toFloat(), size.toFloat())
            lineTo(0f, size.toFloat())
            close()
        }
        paint.color = Color.argb(225, 6, 8, 14)
        canvas.drawPath(frontWave, paint)

        // 序号水印便于肉眼验证连滚张数
        paint.color = Color.argb(220, 255, 255, 255)
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 46f
        paint.isFakeBoldText = true
        canvas.drawText(String.format(Locale.US, "%02d", index + 1), size - 26f, size - 24f, paint)

        return bmp
    }

    private data class ArtworkSpec(
        val title: String,
        val bgStart: Int,
        val bgMid: Int,
        val bgEnd: Int,
        val accentColor: Int,
    )

    private companion object {
        val SAMPLE_SPECS = listOf(
            ArtworkSpec("深夜胶片电台", 0xFF191326.toInt(), 0xFF472235.toInt(), 0xFFC96B38.toInt(), 0xFFE89D4C.toInt()),
            ArtworkSpec("暗夜雨海", 0xFF081326.toInt(), 0xFF0F2C4C.toInt(), 0xFF19668C.toInt(), 0xFF38BDF8.toInt()),
            ArtworkSpec("霓虹合成器", 0xFF1B0E2E.toInt(), 0xFF4C1D6E.toInt(), 0xFFDB2777.toInt(), 0xFFC084FC.toInt()),
            ArtworkSpec("森屿晨雾", 0xFF09211B.toInt(), 0xFF114B3E.toInt(), 0xFF34A083.toInt(), 0xFF34D399.toInt()),
            ArtworkSpec("鎏金爵士", 0xFF14100B.toInt(), 0xFF362512.toInt(), 0xFF9E6D24.toInt(), 0xFFF2C36B.toInt()),
            ArtworkSpec("绯红晚霞", 0xFF280B18.toInt(), 0xFF6B1E38.toInt(), 0xFFD9534F.toInt(), 0xFFFB7185.toInt()),
            ArtworkSpec("极光冰川", 0xFF071A26.toInt(), 0xFF103F52.toInt(), 0xFF22A6B3.toInt(), 0xFF22D3EE.toInt()),
            ArtworkSpec("抹茶几何", 0xFF112014.toInt(), 0xFF2B4F2C.toInt(), 0xFF65A30D.toInt(), 0xFFA3E635.toInt()),
            ArtworkSpec("紫藤星轨", 0xFF17122B.toInt(), 0xFF3B2E73.toInt(), 0xFF6366F1.toInt(), 0xFF818CF8.toInt()),
            ArtworkSpec("暖沙沙丘", 0xFF241911.toInt(), 0xFF694426.toInt(), 0xFFD97706.toInt(), 0xFFFBBF24.toInt()),
        )
    }
}
