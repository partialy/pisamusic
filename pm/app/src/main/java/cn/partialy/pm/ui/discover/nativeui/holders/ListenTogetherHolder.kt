package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.databinding.ItemDiscoverListenTogetherBinding
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette

internal class ListenTogetherHolder(
    private val binding: ItemDiscoverListenTogetherBinding,
    private val onCreateRoomClick: () -> Unit,
    private val onJoinCodeClick: () -> Unit,
    private val onScanClick: () -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    fun bind() {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sky = DiscoverSemanticPalette.tone(ctx, "sky")

        binding.listenTogetherCard.background = DiscoverSemanticPalette.cardBackground(ctx, "sky", 16f)
        binding.listenTogetherIcon.background = DiscoverSemanticPalette.iconBackground(ctx, "sky", 10f)
        binding.listenTogetherPill.background = DiscoverSemanticPalette.pillBackground(
            Color.argb(30, Color.red(sky.accent), Color.green(sky.accent), Color.blue(sky.accent)),
            sky.stroke,
            (1f * density).toInt().coerceAtLeast(1),
        )
        binding.btnCreateRoom.background = DiscoverSemanticPalette.pillBackground(sky.accent)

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
