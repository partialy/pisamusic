package cn.partialy.pm.ui.widget

import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutDownloadQualityBottomSheetBinding
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PmSheetLayoutTest {
    @Test
    fun longDownloadListKeepsActionsReachableAcrossViewportChanges() = onMain { context ->
        val binding = LayoutDownloadQualityBottomSheetBinding.inflate(LayoutInflater.from(context))
        repeat(12) {
            binding.downloadQualityOptionsContainer.addView(
                View(context), LinearLayout.LayoutParams(-1, context.dp(52)),
            )
        }
        binding.root.setPadding(
            binding.root.paddingLeft, binding.root.paddingTop,
            binding.root.paddingRight, binding.root.paddingBottom + context.dp(24),
        )
        for (height in listOf(560, 320, 240, 560)) {
            measure(binding.root, context.dp(320), context.dp(height))
            assertEquals(context.dp(44), binding.downloadQualityConfirmButton.height)
            assertEquals(context.dp(44), binding.downloadQualityCancelButton.height)
            assertTrue(binding.downloadQualityFooter.bottom <= binding.root.height - binding.root.paddingBottom)
            assertTrue(binding.downloadQualityScroll.height > 0)
            assertTrue(binding.downloadQualityScroll.canScrollVertically(1))
        }
    }

    @Test
    fun shortDownloadListDoesNotFillMaximumHeight() = onMain { context ->
        val binding = LayoutDownloadQualityBottomSheetBinding.inflate(LayoutInflater.from(context))
        binding.downloadQualityOptionsContainer.addView(
            View(context), LinearLayout.LayoutParams(-1, context.dp(48)),
        )
        measure(binding.root, context.dp(360), context.dp(640))
        assertTrue(binding.root.height < context.dp(640))
        assertEquals(context.dp(44), binding.downloadQualityConfirmButton.height)
        assertTrue(!binding.downloadQualityScroll.canScrollVertically(1))
    }

    @Test
    fun imeBottomPaddingCompressesScrollBodyAndKeepsFixedFooterReachable() = onMain { context ->
        val binding = LayoutDownloadQualityBottomSheetBinding.inflate(LayoutInflater.from(context))
        repeat(10) {
            binding.downloadQualityOptionsContainer.addView(
                View(context), LinearLayout.LayoutParams(-1, context.dp(48)),
            )
        }
        val baseBottom = binding.root.paddingBottom
        val navBottom = context.dp(24)
        val sheetMaxHeight = context.dp(600)

        for (imeDp in listOf(0, 180, 280, 0)) {
            val appliedBottom = baseBottom + maxOf(navBottom, context.dp(imeDp))
            binding.root.setPadding(
                binding.root.paddingLeft,
                binding.root.paddingTop,
                binding.root.paddingRight,
                appliedBottom,
            )
            measure(binding.root, context.dp(360), sheetMaxHeight)
            assertEquals(context.dp(44), binding.downloadQualityConfirmButton.height)
            assertEquals(context.dp(44), binding.downloadQualityCancelButton.height)
            assertTrue(binding.downloadQualityFooter.bottom <= binding.root.height - binding.root.paddingBottom)
            assertTrue(binding.downloadQualityScroll.height > 0)
        }
    }

    private fun measure(view: View, width: Int, height: Int) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun onMain(block: (Context) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            block(ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Pm))
        }
    }

    private fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
}
