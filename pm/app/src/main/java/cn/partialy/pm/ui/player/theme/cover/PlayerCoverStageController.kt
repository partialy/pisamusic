package cn.partialy.pm.ui.player.theme.cover

import android.graphics.drawable.Drawable
import android.view.View
import cn.partialy.pm.databinding.PlayerPageCoverBinding
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.ResolvedThemePlan
import cn.partialy.pm.ui.player.theme.model.ThemeCoverStageSpec

/**
 * 封面舞台协调器：
 * - 管理 player_page_cover.xml 中并列的 classic-disc（coverStage）与 vinyl-player（vinylCoverStage）
 * - 共享同一份封面 Drawable 分发，不发二次图片请求
 * - 同一时刻仅活跃展示的舞台运行旋转动画，隐藏舞台强制停帧
 */
internal class PlayerCoverStageController(
    private val coverBinding: PlayerPageCoverBinding,
    private val onStageClick: () -> Unit,
    private val onClassicCoverLongPress: () -> Boolean = { false },
) {
    var activeStageType: CoverStageType = CoverStageType.CLASSIC_DISC
        private set

    private var stageActive: Boolean = false
    private var playing: Boolean = false
    private var latestArtwork: Drawable? = null

    init {
        coverBinding.coverStage.setOnClickListener { onStageClick() }
        coverBinding.coverStage.setOnLongClickListener {
            if (activeStageType == CoverStageType.CLASSIC_DISC) {
                onClassicCoverLongPress()
            } else {
                false
            }
        }
        coverBinding.vinylCoverStage.setOnClickListener { onStageClick() }
        applyVisibilityAndActivity()
    }

    fun applyPlan(plan: ResolvedThemePlan) {
        val nextType = if (plan.mode == PlayerThemeMode.CLASSIC) {
            CoverStageType.CLASSIC_DISC
        } else {
            plan.coverStage.stageType
        }
        val spec = if (plan.mode == PlayerThemeMode.CLASSIC) {
            ThemeCoverStageSpec(type = CoverStageType.CLASSIC_DISC.id)
        } else {
            plan.coverStage
        }

        activeStageType = nextType
        if (nextType == CoverStageType.VINYL_PLAYER) {
            coverBinding.vinylCoverStage.bindFrame(spec, plan.assetRootPath)
            latestArtwork?.let { coverBinding.vinylCoverStage.setArtwork(it) }
        } else {
            coverBinding.coverStage.resetTransition()
        }
        applyVisibilityAndActivity()
    }

    fun onArtworkChanged(drawable: Drawable?) {
        latestArtwork = drawable
        coverBinding.compactDisc.setArtwork(drawable)
        coverBinding.vinylCoverStage.setArtwork(drawable)
    }

    fun onSongBound(songKey: String?, switchingSong: Boolean) {
        coverBinding.vinylCoverStage.setSongKey(songKey)
        if (activeStageType == CoverStageType.CLASSIC_DISC) {
            if (switchingSong) coverBinding.coverStage.animateSongChange()
            else if (songKey == null) coverBinding.coverStage.resetTransition()
        } else if (songKey == null) {
            coverBinding.coverStage.resetTransition()
        }
    }

    fun setPlayback(isPlaying: Boolean) {
        playing = isPlaying
        coverBinding.compactDisc.setPlayback(isPlaying)
        coverBinding.vinylCoverStage.setPlayback(isPlaying)
    }

    fun setActive(isActive: Boolean) {
        stageActive = isActive
        applyVisibilityAndActivity()
    }

    fun release() {
        stageActive = false
        latestArtwork = null
        coverBinding.coverStage.setActive(false)
        coverBinding.compactDisc.setActive(false)
        coverBinding.compactDisc.setArtwork(null)
        coverBinding.vinylCoverStage.release()
    }

    private fun applyVisibilityAndActivity() {
        val showClassic = activeStageType == CoverStageType.CLASSIC_DISC
        coverBinding.coverStage.visibility = if (showClassic) View.VISIBLE else View.GONE
        coverBinding.vinylCoverStage.visibility = if (showClassic) View.GONE else View.VISIBLE

        coverBinding.coverStage.setActive(stageActive && showClassic)
        coverBinding.compactDisc.setActive(stageActive && showClassic)
        coverBinding.vinylCoverStage.setActive(stageActive && !showClassic)
    }
}
