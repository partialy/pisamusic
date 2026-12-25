package cn.partialy.pm.ui.home.fm

import android.view.View
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.KgConceptScene
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption

/**
 * 复用全站 `PmAnchoredSelect` 实现收音机顶部 K 场景/频道下拉框与 Q 种子下拉框（亮暗主题自动适配）。
 */
internal object HomeFmDropdownHelper {

    private sealed interface KDropdownEntry {
        data class Scene(val index: Int, val scene: KgConceptScene) : KDropdownEntry
        data class Station(val station: KgFmStation) : KDropdownEntry
    }

    fun showKDropdown(
        anchor: View,
        scenes: List<KgConceptScene>,
        featuredStations: List<KgFmStation>,
        selectedSceneIndex: Int,
        activeStationId: String?,
        onSceneSelected: (Int) -> Unit,
        onStationSelected: (KgFmStation) -> Unit,
    ) {
        val options = ArrayList<PmAnchoredSelectOption<KDropdownEntry>>(scenes.size + featuredStations.size)
        var selectedValue: KDropdownEntry? = null
        scenes.forEachIndexed { idx, scene ->
            val entry = KDropdownEntry.Scene(idx, scene)
            if (activeStationId == null && idx == selectedSceneIndex) selectedValue = entry
            options.add(
                PmAnchoredSelectOption(
                    value = entry,
                    label = "场景 · ${scene.name}",
                ),
            )
        }
        featuredStations.take(8).forEach { station ->
            val entry = KDropdownEntry.Station(station)
            if (activeStationId == station.fmId) selectedValue = entry
            options.add(
                PmAnchoredSelectOption(
                    value = entry,
                    label = "频道 · ${station.name}",
                ),
            )
        }
        if (options.isEmpty()) return
        PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = selectedValue ?: options.first().value,
            minWidthDp = 148,
            maxWidthDp = 240,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 28,
            maxHeightDp = 320,
        ) { picked ->
            when (picked) {
                is KDropdownEntry.Scene -> onSceneSelected(picked.index)
                is KDropdownEntry.Station -> onStationSelected(picked.station)
            }
        }
    }

    fun showQSeedDropdown(
        anchor: View,
        seeds: List<SongInfo>,
        selectedIndex: Int,
        onSeedSelected: (Int) -> Unit,
    ) {
        if (seeds.isEmpty()) return
        val options = seeds.mapIndexed { idx, song ->
            val artist = song.artist.ifBlank { "未知歌手" }
            PmAnchoredSelectOption(
                value = idx,
                label = "${song.name} · $artist",
            )
        }
        PmAnchoredSelect.show(
            anchor = anchor,
            options = options,
            selectedValue = selectedIndex.coerceIn(0, seeds.lastIndex),
            minWidthDp = 160,
            maxWidthDp = 250,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 28,
            maxHeightDp = 300,
            onSelected = onSeedSelected,
        )
    }
}
