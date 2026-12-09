package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityFavoriteArtistsBinding
import cn.partialy.pm.model.ArtistSummary
import cn.partialy.pm.ui.artist.ArtistRowAdapter
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.utils.artist.FavoriteArtistManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
internal class FavoriteArtistsActivity : BaseDownloadActivity() {

    @Inject lateinit var favorites: FavoriteArtistManager

    private lateinit var binding: ActivityFavoriteArtistsBinding
    private lateinit var adapter: ArtistRowAdapter
    private lateinit var searchExpand: PmSearchExpandController
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var searchOpen = false
    private var query = ""

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityFavoriteArtistsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        val miniHeightPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val miniOverlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        binding.favoriteArtistsRoot.applySystemBarsInsets { insets ->
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }
            binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = insets.bottom + miniBottomBase + miniOverlapPx
            }
            binding.favoriteRecycler.updatePadding(bottom = insets.bottom + miniHeightPx + miniBottomBase + dp(20))
        }

        adapter = ArtistRowAdapter(
            click = { ref -> ArtistProfileActivity.start(this, ref) },
            remove = { ref ->
                lifecycleScope.launch {
                    try {
                        favorites.remove(ref.key)
                        PmMessage.success(this@FavoriteArtistsActivity, "已取消收藏")
                    } catch (_: Exception) {
                        PmMessage.error(this@FavoriteArtistsActivity, "取消收藏失败")
                    }
                }
            },
        )
        binding.favoriteRecycler.apply {
            layoutManager = LinearLayoutManager(this@FavoriteArtistsActivity)
            adapter = this@FavoriteArtistsActivity.adapter
            itemAnimator = null
            applyAppearanceFromPrefs()
        }

        binding.backButton.setOnClickListener { if (!closeSearch()) finish() }
        binding.favoriteRefresh.setOnRefreshListener {
            lifecycleScope.launch {
                try {
                    favorites.refresh()
                } finally {
                    binding.favoriteRefresh.isRefreshing = false
                    render()
                }
            }
        }

        searchExpand = PmSearchExpandController(binding.inlineSearchWrap)
        binding.btnInlineSearch.setOnClickListener { if (searchOpen) closeSearch() else openSearch() }
        binding.inlineSearchCollapse.setOnClickListener { closeSearch() }
        binding.inlineSearchClear.setOnClickListener { binding.inlineSearchInput.text.clear() }
        binding.inlineSearchInput.doAfterTextChanged { editable ->
            val next = editable?.toString()?.trim().orEmpty()
            binding.inlineSearchClear.isVisible = !editable.isNullOrEmpty()
            if (query != next) {
                query = next
                render()
            }
        }
        binding.inlineSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }

        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@FavoriteArtistsActivity)
        }

        lifecycleScope.launch { favorites.favorites.collect { render() } }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.favoriteRecycler.applyAppearanceFromPrefs()
        }
    }

    override fun onDestroy() {
        if (::searchExpand.isInitialized) searchExpand.dispose()
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        super.onDestroy()
    }

    private fun render() {
        val all = favorites.favorites.value
        binding.artistCountText.text = "${all.size} 位"
        val filtered = all
            .filter { query.isBlank() || it.ref.name.contains(query, ignoreCase = true) }
            .map { ArtistSummary(it.ref) }
        adapter.submitList(filtered)
        binding.favoriteState.isVisible = filtered.isEmpty()
        binding.favoriteState.stateKind = if (query.isNotEmpty()) PmStateKind.SEARCH_EMPTY else PmStateKind.FAVORITE_EMPTY
        binding.favoriteState.text = if (query.isNotEmpty()) "没有匹配的收藏歌手" else "暂无收藏歌手"
    }

    private fun openSearch() {
        searchOpen = true
        binding.btnInlineSearch.setColorFilter(getColor(R.color.search_brand))
        searchExpand.show(true, true)
        binding.inlineSearchInput.requestFocus()
        binding.inlineSearchInput.post {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(binding.inlineSearchInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun closeSearch(): Boolean {
        if (!searchOpen) return false
        searchOpen = false
        binding.btnInlineSearch.setColorFilter(getColor(R.color.search_text_secondary))
        binding.inlineSearchInput.text.clear()
        binding.inlineSearchInput.clearFocus()
        hideKeyboard()
        searchExpand.show(false, true)
        return true
    }

    private fun hideKeyboard() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.inlineSearchInput.windowToken, 0)
    }

    companion object {
        fun start(context: Context) =
            AppActivityTransitions.startMiniPlayerPage(context, Intent(context, FavoriteArtistsActivity::class.java))
    }
}
