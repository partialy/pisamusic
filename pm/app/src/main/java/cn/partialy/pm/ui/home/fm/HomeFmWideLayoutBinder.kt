package cn.partialy.pm.ui.home.fm

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import cn.partialy.pm.databinding.FragmentHomeFmBinding
import cn.partialy.pm.databinding.LayoutFmPaneKBinding
import cn.partialy.pm.databinding.LayoutFmPaneQBinding
import cn.partialy.pm.databinding.LayoutFmPaneYBinding
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.home.fm.radio.FmRadioCabinetRenderer
import kotlin.math.roundToInt

/** FM 宽屏首行复用同一套收音机和快捷控件，窄窗口恢复原有纵向顺序。 */
internal class HomeFmWideLayoutBinder(
    private val binding: FragmentHomeFmBinding,
    private val source: FmSource,
    private val paneY: LayoutFmPaneYBinding?,
    private val paneK: LayoutFmPaneKBinding?,
    private val paneQ: LayoutFmPaneQBinding?,
    private val onWideModeChanged: (Boolean) -> Unit,
) {
    private val context = binding.root.context
    private val density = context.resources.displayMetrics.density
    private val quickSection: LinearLayout = when (source) {
        FmSource.K -> requireNotNull(paneK).fmKSceneSection
        FmSource.Y -> requireNotNull(paneY).fmYSceneSection
        FmSource.Q -> requireNotNull(paneQ).fmQSeedSection
    }
    private val originalParent = quickSection.parent as LinearLayout
    private val originalIndex = originalParent.indexOfChild(quickSection)
    private val originalParams = LinearLayout.LayoutParams(quickSection.layoutParams as LinearLayout.LayoutParams)
    private var isWide = false
    private var sourceAvailable = true
    private var lastTopRowWidth = -1
    private var lastRootWidth = -1
    private var lastRootHeight = -1
    private var lastPaddingTop = -1
    private var lastPaddingBottom = -1
    private var disposed = false
    private var geometryPostScheduled = false
    private val pendingGeometryRunnable = Runnable {
        geometryPostScheduled = false
        if (!disposed) {
            applyGeometry()
        }
    }
    private val layoutListener = View.OnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
        if (r - l != oldR - oldL || b - t != oldB - oldT) {
            scheduleGeometryUpdate()
        }
    }

    init {
        binding.root.addOnLayoutChangeListener(layoutListener)
        binding.fmTopRow.addOnLayoutChangeListener(layoutListener)
        updateGeometry()
    }

    fun setSourceAvailable(available: Boolean) {
        if (sourceAvailable == available) return
        sourceAvailable = available
        updateSlotVisibility()
    }

    fun dispose() {
        disposed = true
        geometryPostScheduled = false
        binding.fmTopRow.removeCallbacks(pendingGeometryRunnable)
        binding.root.removeOnLayoutChangeListener(layoutListener)
        binding.fmTopRow.removeOnLayoutChangeListener(layoutListener)
    }

    fun updateGeometry() {
        if (disposed) return
        if (binding.root.isInLayout || binding.fmTopRow.isInLayout) {
            scheduleGeometryUpdate()
            return
        }
        applyGeometry()
    }

    private fun scheduleGeometryUpdate() {
        if (disposed || geometryPostScheduled) return
        geometryPostScheduled = true
        binding.fmTopRow.post(pendingGeometryRunnable)
    }

    private fun applyGeometry() {
        val width = binding.fmTopRow.width.takeIf { it > 0 } ?: return
        val rootWidth = binding.root.width.takeIf { it > 0 } ?: (width + dp(30))
        val height = binding.root.height.takeIf { it > 0 } ?: return
        val padTop = binding.fmScrollView.paddingTop
        val padBottom = binding.fmContentContainer.paddingBottom
        if (width == lastTopRowWidth &&
            rootWidth == lastRootWidth &&
            height == lastRootHeight &&
            padTop == lastPaddingTop &&
            padBottom == lastPaddingBottom
        ) {
            return
        }
        lastTopRowWidth = width
        lastRootWidth = rootWidth
        lastRootHeight = height
        lastPaddingTop = padTop
        lastPaddingBottom = padBottom

        // 宽屏断点与 layout-w720dp-h500dp-land 对齐，直接按宿主可用宽度判定。
        val wide = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootWidth,
            windowHeightPx = height,
            isLandscape = PmAdaptiveMetrics.isLandscape(context),
            density = density,
        )
        var layoutMutated = false
        if (wide != isWide) {
            isWide = wide
            moveQuickSection(wide)
            when (source) {
                FmSource.K -> {
                    val padding = if (wide) 0 else dp(15)
                    requireNotNull(paneK).fmKSceneSection.updatePaddingRelative(start = padding, end = padding)
                }
                FmSource.Y -> updateYSceneCards(wide)
                FmSource.Q -> updateQSeedLayout(wide)
            }
            binding.fmTopRow.updateLayoutParams<LinearLayout.LayoutParams> {
                bottomMargin = dp(if (wide) 4 else 14)
            }
            updateSlotVisibility()
            onWideModeChanged(wide)
            layoutMutated = true
        }

        val radioWidth = if (wide) {
            val availableWidth = (width - dp(20)).coerceAtLeast(1)
            val usableHeight = (height - padTop - padBottom)
                .coerceAtLeast(dp(220))
            val widthByHeight = (usableHeight * FmRadioCabinetRenderer.LOGICAL_W / FmRadioCabinetRenderer.LOGICAL_H).roundToInt()
            minOf((availableWidth * .52f).roundToInt(), dp(500), widthByHeight, availableWidth - dp(280))
                .coerceAtLeast(1)
        } else ViewGroup.LayoutParams.MATCH_PARENT
        if (binding.fmRadioStage.layoutParams.width != radioWidth) {
            binding.fmRadioStage.updateLayoutParams { this.width = radioWidth }
            layoutMutated = true
        }
        if (layoutMutated || (wide && binding.fmRadioStage.width != radioWidth)) {
            binding.fmRadioStage.requestLayout()
            binding.fmTopQuickSlot.requestLayout()
            binding.fmTopRow.requestLayout()
        }
    }

    private fun moveQuickSection(wide: Boolean) {
        (quickSection.parent as ViewGroup).removeView(quickSection)
        if (wide) {
            binding.fmTopQuickSlot.addView(quickSection, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        } else {
            originalParent.addView(quickSection, originalIndex, LinearLayout.LayoutParams(originalParams))
        }
    }

    private fun updateSlotVisibility() {
        binding.fmTopQuickSlot.isVisible = isWide && sourceAvailable
        binding.fmTopRow.gravity = if (isWide && !sourceAvailable) Gravity.CENTER else Gravity.CENTER_VERTICAL
    }

    private fun updateYSceneCards(wide: Boolean) {
        val y = paneY ?: return
        y.fmYScenesRow.orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val scenes = listOf(
            YSceneViews(y.fmYSceneExercise, y.fmYExerciseContent, y.fmYExerciseIconWell, y.fmYExerciseText, y.fmYExerciseLed),
            YSceneViews(y.fmYSceneFocus, y.fmYFocusContent, y.fmYFocusIconWell, y.fmYFocusText, y.fmYFocusLed),
            YSceneViews(y.fmYSceneNight, y.fmYNightContent, y.fmYNightIconWell, y.fmYNightText, y.fmYNightLed),
        )
        scenes.forEachIndexed { index, scene ->
            scene.card.layoutParams = LinearLayout.LayoutParams(
                if (wide) ViewGroup.LayoutParams.MATCH_PARENT else 0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                if (wide) 0f else 1f,
            ).apply {
                if (wide && index > 0) topMargin = dp(8)
                if (!wide && index == 1) {
                    marginStart = dp(9)
                    marginEnd = dp(9)
                }
            }
            scene.card.minimumHeight = if (wide) dp(72) else 0
            scene.content.orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            scene.content.gravity = if (wide) Gravity.CENTER_VERTICAL else Gravity.TOP
            scene.content.updateLayoutParams<FrameLayout.LayoutParams> {
                gravity = if (wide) Gravity.CENTER_VERTICAL else Gravity.TOP
            }
            scene.content.updatePaddingRelative(end = if (wide) dp(16) else 0)
            scene.icon.updateLayoutParams<LinearLayout.LayoutParams> {
                bottomMargin = if (wide) 0 else dp(10)
                marginEnd = if (wide) dp(12) else 0
            }
            scene.text.updateLayoutParams<LinearLayout.LayoutParams> {
                width = if (wide) 0 else ViewGroup.LayoutParams.MATCH_PARENT
                weight = if (wide) 1f else 0f
            }
            scene.led.updateLayoutParams<FrameLayout.LayoutParams> {
                gravity = Gravity.END or (if (wide) Gravity.CENTER_VERTICAL else Gravity.TOP)
                topMargin = if (wide) 0 else dp(12)
            }
        }
    }

    private fun updateQSeedLayout(wide: Boolean) {
        val q = paneQ ?: return
        val row = q.fmQSeedRow
        (row.parent as ViewGroup).removeView(row)
        row.orientation = if (wide) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        q.fmQSeedScroll.isVisible = !wide
        if (wide) {
            q.fmQSeedSection.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        } else {
            q.fmQSeedScroll.addView(row, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
        }
    }

    private data class YSceneViews(
        val card: FrameLayout,
        val content: LinearLayout,
        val icon: FrameLayout,
        val text: LinearLayout,
        val led: View,
    )

    private fun dp(value: Int): Int = (value * density).roundToInt()
}
