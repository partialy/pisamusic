package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.databinding.ItemDiscoverListenTogetherBinding
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette

internal class ListenTogetherHolder(
    private val binding: ItemDiscoverListenTogetherBinding,
    private val onCreateRoomClick: () -> Unit,
    private val onJoinCodeClick: () -> Unit,
    private val onScanClick: () -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind(tabletWideMode: Boolean = false, paired: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        binding.root.setPadding(sidePad, 0, sidePad, (14 * density).toInt())

        val card = binding.listenTogetherCard
        val cardPad = ((if (tabletWideMode) 18 else 14) * density).toInt()
        card.setPadding(cardPad, cardPad, cardPad, cardPad)
        // 平板宽屏配对时与 Banner 严格等高（172dp），并将头部垂直居中、底部按钮栏压底对齐。
        val targetCardH = if (tabletWideMode && paired) {
            (172 * density).toInt()
        } else {
            ViewGroup.LayoutParams.WRAP_CONTENT
        }
        if (card.layoutParams.height != targetCardH) {
            card.layoutParams = card.layoutParams.apply { height = targetCardH }
        }
        val headerRow = card.getChildAt(0) as? LinearLayout
        val actionsRow = card.getChildAt(1) as? LinearLayout
        if (headerRow != null) {
            headerRow.gravity = Gravity.CENTER_VERTICAL
            headerRow.layoutParams = if (tabletWideMode && paired) {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            } else {
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }
        if (actionsRow != null) {
            val btnH = ((if (tabletWideMode && paired) 38 else 34) * density).toInt()
            listOf(binding.btnCreateRoom, binding.btnJoinRoomCode, binding.btnScanRoom).forEach { btn ->
                if (btn.layoutParams.height != btnH) {
                    btn.layoutParams = btn.layoutParams.apply { height = btnH }
                }
            }
        }

        val sky = DiscoverSemanticPalette.tone(ctx, "sky")

        binding.listenTogetherCard.background = DiscoverSemanticPalette.cardBackground(ctx, "sky", 16f)
        binding.listenTogetherIcon.background = DiscoverSemanticPalette.iconBackground(ctx, "sky", 10f)
        binding.listenTogetherPill.background = DiscoverSemanticPalette.pillBackground(
            Color.argb(30, Color.red(sky.accent), Color.green(sky.accent), Color.blue(sky.accent)),
            sky.stroke,
            (1f * density).toInt().coerceAtLeast(1),
        )
        binding.btnCreateRoom.background = DiscoverSemanticPalette.ctaPillBackground(ctx, "sky")

        val secondaryBg = DiscoverSemanticPalette.pillBackground(
            Color.argb(26, Color.red(sky.accent), Color.green(sky.accent), Color.blue(sky.accent)),
            sky.stroke,
            (1f * density).toInt().coerceAtLeast(1),
        )
        binding.btnJoinRoomCode.background = secondaryBg
        binding.btnScanRoom.background = DiscoverSemanticPalette.pillBackground(
            Color.argb(26, Color.red(sky.accent), Color.green(sky.accent), Color.blue(sky.accent)),
            sky.stroke,
            (1f * density).toInt().coerceAtLeast(1),
        )

        binding.btnCreateRoom.setOnClickListener { onCreateRoomClick() }
        binding.btnJoinRoomCode.setOnClickListener { onJoinCodeClick() }
        binding.btnScanRoom.setOnClickListener { onScanClick() }
    }
}
