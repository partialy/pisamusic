package cn.partialy.pm.ui.search

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutHostSearchOverlayBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredMenuMotion
import cn.partialy.pm.ui.widget.observeSongListPlaybackState

/**
 * 宿主内统一歌曲搜索覆盖层控制器。
 * 复用宿主底部的迷你播放器（覆盖层位于迷你播放器之下），提供纵深滑入/滑出过渡动画。
 */
class HostSearchOverlayController private constructor(
    private val activity: FragmentActivity,
    private val binding: LayoutHostSearchOverlayBinding,
    private val underlyingViews: List<View>,
    private val onVisibilityChanged: ((Boolean) -> Unit)? = null,
) {
    private val interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val enterOffsetPx = activity.resources.displayMetrics.density * ENTER_OFFSET_DP
    private val underlyingParallaxPx = activity.resources.displayMetrics.density * UNDERLYING_PARALLAX_DP

    private var transitionAnimator: ValueAnimator? = null
    private var isOpen = false
    private var isOpening = false
    private var isClosing = false
    private var disposed = false
    private var suppressingTextChange = false
    private var query = ""

    private var songsAdapter: PlaylistDetailContentAdapter? = null
    private var songsEmptyMessageRes: Int = R.string.playlist_detail_search_empty

    val isShowing: Boolean
        get() = isOpen || isOpening || isClosing

    init {
        binding.searchOverlayRoot.setOnClickListener { }
        binding.searchBackButton.setOnClickListener { close() }
        binding.clearSearchButton.setOnClickListener {
            binding.searchInput.text?.clear()
            binding.searchInput.requestFocus()
        }
        binding.searchInput.doAfterTextChanged { editable ->
            val raw = editable?.toString().orEmpty()
            binding.clearSearchButton.isVisible = raw.isNotEmpty()
            if (suppressingTextChange) return@doAfterTextChanged
            query = raw.trim()
            onQueryChanged()
        }
        binding.searchInput.setOnEditorActionListener { view, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            PmImeActions.hide(view, clearFocus = true)
            true
        }
    }

    /** 同步状态栏高度与列表底部安全留白（保留原左右/顶部 padding）。 */
    fun applyInsets(topPx: Int, bottomPaddingPx: Int) {
        if (disposed) return
        binding.statusBarSpacer.updateLayoutParams { height = topPx }
        binding.searchResultsRecyclerView.updatePadding(bottom = bottomPaddingPx)
    }

    /** 打开搜索覆盖层并刷新初始候选歌曲。 */
    fun open(
        hint: CharSequence,
        songs: List<SongInfo>,
        @StringRes emptyMessageRes: Int = R.string.playlist_detail_search_empty,
    ) {
        if (disposed || isOpen || isOpening || isClosing) return
        binding.searchInput.hint = hint
        resetQuerySilently()
        updateSongs(songs, emptyMessageRes)
        showOverlay()
    }

    /** 宿主数据变更时实时更新搜索源数据。 */
    fun updateSongs(
        songs: List<SongInfo>,
        @StringRes emptyMessageRes: Int? = null,
    ) {
        val adapter = songsAdapter ?: return
        if (emptyMessageRes != null) {
            songsEmptyMessageRes = emptyMessageRes
        }
        adapter.setStaticSongs(songs, songsEmptyMessageRes)
        adapter.setSearchQuery(query)
        updateSongResultState()
    }

    /** 通知歌曲列表红心等行内状态刷新。 */
    fun notifyDataSetChanged() {
        songsAdapter?.notifyDataSetChanged()
    }

    /** 通知单首歌曲行内状态刷新。 */
    fun notifySongChanged(song: SongInfo) {
        songsAdapter?.notifySongChanged(song)
    }

    /** 退出搜索覆盖层；若未打开则返回 false，交给宿主执行默认返回。 */
    fun close(): Boolean {
        if (disposed) return false
        if (!isOpen && !isOpening && !isClosing) return false
        if (isClosing) return true

        PmImeActions.hide(binding.searchInput, clearFocus = true)
        val startOverlayAlpha = binding.searchOverlayRoot.alpha
        val startOverlayX = binding.searchOverlayRoot.translationX
        val startUnderlyingAlphas = underlyingViews.map { it.alpha }
        val startUnderlyingXs = underlyingViews.map { it.translationX }

        cancelAnimator()
        isOpening = false
        isClosing = true

        if (AnchoredMenuMotion.isReduceMotionEnabled(activity)) {
            finishClose()
            return true
        }

        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = EXIT_DURATION_MS
            interpolator = this@HostSearchOverlayController.interpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                binding.searchOverlayRoot.alpha = startOverlayAlpha + (0f - startOverlayAlpha) * f
                binding.searchOverlayRoot.translationX = startOverlayX + (enterOffsetPx - startOverlayX) * f
                underlyingViews.forEachIndexed { index, view ->
                    val sa = startUnderlyingAlphas[index]
                    val sx = startUnderlyingXs[index]
                    view.alpha = sa + (1f - sa) * f
                    view.translationX = sx + (0f - sx) * f
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    transitionAnimator = null
                    if (!cancelled && !disposed) {
                        finishClose()
                    }
                }
            })
            start()
        }
        return true
    }

    fun dispose() {
        disposed = true
        cancelAnimator()
        resetVisualState()
        binding.searchBackButton.setOnClickListener(null)
        binding.clearSearchButton.setOnClickListener(null)
        binding.searchOverlayRoot.setOnClickListener(null)
        binding.searchResultsRecyclerView.adapter = null
        songsAdapter = null
    }

    private fun showOverlay() {
        cancelAnimator()
        isClosing = false
        isOpening = true
        onVisibilityChanged?.invoke(true)

        val overlay = binding.searchOverlayRoot
        overlay.visibility = View.VISIBLE

        if (AnchoredMenuMotion.isReduceMotionEnabled(activity)) {
            overlay.alpha = 1f
            overlay.translationX = 0f
            underlyingViews.forEach { view ->
                view.alpha = UNDERLYING_DIM_ALPHA
                view.translationX = -underlyingParallaxPx
            }
            isOpening = false
            isOpen = true
            requestSearchInputFocus()
            return
        }

        overlay.alpha = 0f
        overlay.translationX = enterOffsetPx
        underlyingViews.forEach { view ->
            view.alpha = 1f
            view.translationX = 0f
        }

        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ENTER_DURATION_MS
            interpolator = this@HostSearchOverlayController.interpolator
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                overlay.alpha = f
                overlay.translationX = enterOffsetPx * (1f - f)
                underlyingViews.forEach { view ->
                    view.alpha = 1f + (UNDERLYING_DIM_ALPHA - 1f) * f
                    view.translationX = -underlyingParallaxPx * f
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    transitionAnimator = null
                    if (!cancelled && !disposed) {
                        overlay.alpha = 1f
                        overlay.translationX = 0f
                        underlyingViews.forEach { view ->
                            view.alpha = UNDERLYING_DIM_ALPHA
                            view.translationX = -underlyingParallaxPx
                        }
                        isOpening = false
                        isOpen = true
                        requestSearchInputFocus()
                    }
                }
            })
            start()
        }
        binding.searchInput.post {
            if (!disposed && (isOpening || isOpen) && !isClosing) {
                PmImeActions.show(binding.searchInput, requestFocus = true)
            }
        }
    }

    private fun requestSearchInputFocus() {
        binding.searchInput.post {
            if (disposed || (!isOpen && !isOpening) || isClosing) return@post
            PmImeActions.show(binding.searchInput, requestFocus = true)
        }
    }

    private fun finishClose() {
        isOpening = false
        isClosing = false
        isOpen = false
        binding.searchOverlayRoot.visibility = View.GONE
        resetVisualState()
        resetQuerySilently()
        onQueryChanged()
        onVisibilityChanged?.invoke(false)
    }

    private fun resetVisualState() {
        binding.searchOverlayRoot.alpha = 1f
        binding.searchOverlayRoot.translationX = 0f
        underlyingViews.forEach { view ->
            view.alpha = 1f
            view.translationX = 0f
        }
    }

    private fun resetQuerySilently() {
        query = ""
        suppressingTextChange = true
        binding.searchInput.text?.clear()
        suppressingTextChange = false
        binding.clearSearchButton.isVisible = false
    }

    private fun cancelAnimator() {
        transitionAnimator?.removeAllListeners()
        transitionAnimator?.cancel()
        transitionAnimator = null
    }

    private fun onQueryChanged() {
        songsAdapter?.setSearchQuery(query)
        updateSongResultState()
    }

    private fun updateSongResultState() {
        val adapter = songsAdapter ?: return
        val hasQuery = query.isNotEmpty()
        binding.playAllBar.root.isVisible = hasQuery
        binding.searchResultsRecyclerView.isVisible = hasQuery
        binding.playAllBar.trackCountTextViewSticky.text = activity.getString(
            R.string.playlist_track_count_compact,
            adapter.visibleSongCount,
        )
    }

    companion object {
        private const val ENTER_DURATION_MS = 320L
        private const val EXIT_DURATION_MS = 280L
        private const val ENTER_OFFSET_DP = 24f
        private const val UNDERLYING_PARALLAX_DP = 8f
        private const val UNDERLYING_DIM_ALPHA = 0.85f

        /** 歌曲搜索模式：复用歌单详情列表项与播放全部工具条。 */
        fun forSongs(
            activity: FragmentActivity,
            binding: LayoutHostSearchOverlayBinding,
            musicController: MusicController,
            underlyingViews: List<View>,
            isSongLiked: (SongInfo) -> Boolean,
            onSongClick: (SongInfo) -> Unit,
            onPlayAll: (List<SongInfo>) -> Unit,
            onLoveClick: (SongInfo) -> Unit,
            onMoreClick: (SongInfo) -> Unit,
            onVisibilityChanged: ((Boolean) -> Unit)? = null,
            lifecycleOwner: LifecycleOwner = activity,
        ): HostSearchOverlayController {
            val controller = HostSearchOverlayController(
                activity = activity,
                binding = binding,
                underlyingViews = underlyingViews,
                onVisibilityChanged = onVisibilityChanged,
            )
            val adapter = PlaylistDetailContentAdapter(
                onSongClick = onSongClick,
                isSongLiked = isSongLiked,
                onLoveClick = onLoveClick,
                onMoreClick = onMoreClick,
            )
            controller.songsAdapter = adapter
            lifecycleOwner.observeSongListPlaybackState(musicController, adapter)
            binding.searchResultsRecyclerView.apply {
                applyAppearanceFromPrefs()
                layoutManager = LinearLayoutManager(activity)
                this.adapter = adapter
                itemAnimator = null
            }
            binding.playAllBar.sortPlaylistButton.isVisible = false
            binding.playAllBar.batchPlaylistButton.isVisible = false
            binding.playAllBar.stickyPlayAllRow.setBackgroundColor(Color.TRANSPARENT)
            binding.playAllBar.stickyPlayAllRow.setOnClickListener { }
            binding.playAllBar.btnPlayAllSticky.setOnClickListener {
                val list = adapter.currentSongs
                if (adapter.visibleSongCount > 0 && list.isNotEmpty()) {
                    onPlayAll(list)
                }
            }
            ImageViewCompat.setImageTintList(
                binding.playAllBar.btnPlayAllSticky,
                ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.primary)),
            )
            return controller
        }
    }
}
