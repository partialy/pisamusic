package cn.partialy.pm.ui.player.theme.settings

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.SheetPlayerThemeQuickBinding
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal object PlayerThemeQuickSheet {
    fun show(activity: FragmentActivity, onClosed: () -> Unit, onMore: () -> Unit): BottomSheetDialog {
        val dialog = PmBottomSheet.createDialog(activity)
        val binding = SheetPlayerThemeQuickBinding.inflate(activity.layoutInflater)
        val registry = ThemeConfigRepository.registry(activity)
        var navigate = false
        var closed = false
        val adapter = QuickThemeAdapter { item ->
            if (closed) return@QuickThemeAdapter
            val current = ThemeConfigRepository.read(activity)
            val active = QuickThemeItemFactory.create(activity, current, registry).firstOrNull { it.selected }
            if (active?.stableId == item.stableId) return@QuickThemeAdapter
            runCatching {
                val style = item.classicStyle
                if (style != null) ThemeConfigRepository.setClassicBackground(activity, style)
                else item.themeId?.let { ThemeConfigRepository.selectRefreshedTheme(activity, it) }
            }.onFailure { PmMessage.error(activity, R.string.player_theme_quick_select_failed, dialog = dialog) }
        }
        binding.quickThemeList.layoutManager = LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false)
        binding.quickThemeList.adapter = adapter
        binding.quickThemeList.itemAnimator = null
        val initial = QuickThemeItemFactory.create(activity, ThemeConfigRepository.read(activity), registry)
        adapter.submitList(initial) {
            if (!closed) initial.indexOfFirst { it.selected }.takeIf { it >= 0 }?.let {
                binding.quickThemeList.scrollToPosition(it)
            }
        }
        binding.quickThemeMore.setOnClickListener {
            if (!closed) {
                navigate = true
                dialog.dismiss()
            }
        }
        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }
        val job = activity.lifecycleScope.launch {
            ThemeConfigRepository.profileFlow(activity).collect { profile ->
                if (!closed) adapter.submitList(QuickThemeItemFactory.create(activity, profile, registry))
            }
        }
        dialog.setOnDismissListener {
            closed = true
            job.cancel()
            binding.quickThemeList.adapter = null
            onClosed()
            if (navigate && !activity.isFinishing && !activity.isDestroyed) onMore()
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
