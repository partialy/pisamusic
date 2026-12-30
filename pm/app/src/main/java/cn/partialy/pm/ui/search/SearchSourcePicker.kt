package cn.partialy.pm.ui.search

import android.widget.TextView
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivitySearchBinding
import cn.partialy.pm.ui.widget.PmCapsuleItem
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption

internal class SearchSourcePicker(
    private val binding: ActivitySearchBinding,
    private val viewModel: SearchViewModel,
    private val isShowingResults: () -> Boolean,
) {
    private val context get() = binding.root.context
    private var sourcePopup: PmAnchoredPopupHandle? = null
    private var hasRenderedSourceCapsules = false

    fun bind() {
        binding.searchSourceCard.setOnClickListener {
            showSourceDropdown()
        }
        binding.searchSourceCapsuleStrip.onItemClick = { item ->
            val source = viewModel.availableSearchSources().firstOrNull { it.name == item.id }
            if (source != null) {
                viewModel.setSearchSource(
                    source,
                    persist = true,
                    reSearchIfKeywordPresent = isShowingResults(),
                )
            }
        }
        render(
            sources = viewModel.availableSources.value.orEmpty(),
            selected = viewModel.searchSource.value,
        )
    }

    fun render(
        sources: List<SearchSource>,
        selected: SearchSource?,
    ) {
        binding.searchSourceCapsuleStrip.isVisible = sources.isNotEmpty()
        if (sources.isEmpty()) return
        val items = sources.map { source ->
            PmCapsuleItem(
                id = source.name,
                label = SongSourceTagBinder.shortLabel(
                    context = context,
                    type = source.songType,
                    showKuwoMusicServiceLabel = source.showsMusicServiceKuwoLabel,
                ),
                dotColor = SongSourceTagBinder.dotColor(context, source.songType),
                contentDescription = context.getString(
                    R.string.search_source_option_cd,
                    searchSourceDisplayName(source),
                ),
            )
        }
        val animate = hasRenderedSourceCapsules
        binding.searchSourceCapsuleStrip.submitItems(
            items = items,
            selectedId = selected?.name,
            scrollToSelected = selected != null,
            animateScroll = animate,
        )
        hasRenderedSourceCapsules = true
    }

    private fun searchSourceDisplayName(source: SearchSource): String = when (source) {
        SearchSource.KGL -> "酷狗概念版"
        SearchSource.KW -> context.getString(R.string.search_source_kw_name)
        SearchSource.KUWO_MUSIC_SERVICE -> context.getString(R.string.search_source_kw_music_service_name)
        SearchSource.QQ -> context.getString(R.string.search_source_qq_name)
        SearchSource.SODA -> context.getString(R.string.search_source_soda_name)
        SearchSource.MIGU -> context.getString(R.string.search_source_migu_name)
        SearchSource.QIANQIAN -> context.getString(R.string.search_source_qianqian_name)
        SearchSource.FIVESING -> context.getString(R.string.search_source_fivesing_name)
        SearchSource.BILIBILI -> context.getString(R.string.search_source_bilibili_name)
        SearchSource.APPLE -> context.getString(R.string.search_source_apple_name)
        SearchSource.JAMENDO -> context.getString(R.string.search_source_jamendo_name)
        SearchSource.JOOX -> context.getString(R.string.search_source_joox_name)
        SearchSource.KG, SearchSource.WY -> source.name
    }

    private fun showSourceDropdown() {
        viewModel.refreshSearchSources()
        val options = viewModel.availableSearchSources()
        if (options.isEmpty()) return
        val current = viewModel.searchSource.value ?: options.first()
        val selectOptions = options.map { source ->
            PmAnchoredSelectOption(
                value = source,
                label = null,
                bindLeadingTag = { tag -> bindTag(tag, source) },
                contentDescription = context.getString(
                    R.string.search_source_option_cd,
                    searchSourceDisplayName(source),
                ),
            )
        }
        val anchorWidthDp = (binding.searchSourceCard.width / context.resources.displayMetrics.density).toInt()
        sourcePopup = PmAnchoredSelect.show(
            anchor = binding.searchSourceCard,
            options = selectOptions,
            selectedValue = current,
            arrowView = binding.searchSourceArrow,
            minWidthDp = anchorWidthDp.coerceAtLeast(88),
            maxWidthDp = 148,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 40,
            onSelected = { source -> viewModel.setSearchSource(source, persist = true) },
        )
    }

    fun bindTag(tag: TextView, source: SearchSource) {
        SongSourceTagBinder.bind(
            tag,
            source.songType,
            showKuwoMusicServiceLabel = source.showsMusicServiceKuwoLabel,
        )
    }

    fun dismiss() {
        sourcePopup?.dismissImmediate()
        sourcePopup = null
    }

    fun dispose() {
        dismiss()
        binding.searchSourceCard.setOnClickListener(null)
        binding.searchSourceCapsuleStrip.onItemClick = null
    }
}
