package cn.partialy.pm.activity

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivitySongCommentsBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.comment.CommentIdentityUnavailable
import cn.partialy.pm.network.comment.CommentSong
import cn.partialy.pm.network.comment.CommentSort
import cn.partialy.pm.network.comment.SongComment
import cn.partialy.pm.network.comment.SongCommentRepository
import cn.partialy.pm.player.CommentVoicePlayer
import cn.partialy.pm.player.CommentVoiceSnapshot
import cn.partialy.pm.ui.comment.CommentRow
import cn.partialy.pm.ui.comment.CommentTextFormatter
import cn.partialy.pm.ui.comment.SongCommentAdapter
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import com.google.android.material.appbar.AppBarLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs

@UnstableApi
@AndroidEntryPoint
class SongCommentsActivity : BaseActivity() {
    @Inject lateinit var repository: SongCommentRepository
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    private var voice: CommentVoicePlayer? = null

    private class Feed {
        val comments = linkedMapOf<String, SongComment>()
        var page = 1
        var cursor: String? = null
        var hasMore = true
        var loading = false
        var error: Int? = null
        var job: Job? = null
    }

    private lateinit var binding: ActivitySongCommentsBinding
    private lateinit var song: CommentSong
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var adapter: SongCommentAdapter

    private var main = Feed()
    private val replies = mutableMapOf<String, Feed>()
    private val expanded = mutableSetOf<String>()
    private var songId: String? = null
    private var total: Long? = null
    private var sort = CommentSort.RECOMMEND
    private var pendingScrollToTop = false
    private var pendingAnchorCommentId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.getStringExtra("source")?.let { key -> SongType.entries.find { it.name == key } }
        val id = intent.getStringExtra("id")
        if (id.isNullOrBlank() || source !in setOf(SongType.KG, SongType.WY)) {
            finish()
            return
        }
        song = CommentSong(
            checkNotNull(source),
            id,
            intent.getStringExtra("mixId"),
            intent.getStringExtra("title").orEmpty(),
            intent.getStringExtra("artist").orEmpty(),
            intent.getStringExtra("cover").orEmpty(),
        )
        sort = CommentSort.entries.getOrElse(savedInstanceState?.getInt("sort") ?: 0) { CommentSort.RECOMMEND }
        binding = ActivitySongCommentsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = SongCommentAdapter(
            onVoice = { voice?.toggle(it) },
            onToggleReplies = { toggleReplies(it) },
            onLoadMoreReplies = { parent ->
                val feed = replies.getOrPut(parent.id, ::Feed)
                if (!feed.loading && (feed.error != null || feed.hasMore)) {
                    load(feed, parent)
                }
            },
        )

        voice = CommentVoicePlayer(
            context = this,
            scope = lifecycleScope,
            music = musicController,
            inRoom = { listenTogetherManager.state.value.let { it.enabled || it.joining } },
            onState = { if (!isDestroyed && ::binding.isInitialized) render() },
            onBlocked = { PmMessage.info(this, it) },
        )
        lifecycleScope.launch {
            listenTogetherManager.state.collect { if (it.enabled || it.joining) voice?.stop(false) }
        }
        bindPage()
        load(main)
    }

    override fun finish() {
        voice?.release()
        voice = null
        super.finish()
    }

    override fun onStop() {
        if (!isChangingConfigurations) voice?.stop()
        super.onStop()
    }

    override fun onDestroy() {
        voice?.release()
        voice = null
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("sort", sort.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun bindPage() {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            binding.statusSpacer.updateLayoutParams { height = bars.top }
            binding.commentList.updatePadding(bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        binding.backButton.setOnClickListener { finish() }

        val coverData = SongCoverUrl.getSongCover(song.source, song.cover).ifBlank { null }
        binding.songCover.load(coverData) {
            placeholder(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
        }
        binding.miniSongCover.load(coverData) {
            placeholder(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
        }

        binding.songName.text = song.title.ifBlank { getString(R.string.view_song_comments) }
        binding.songArtist.text = song.artist
        binding.songArtist.isVisible = song.artist.isNotBlank()
        binding.miniSongTitle.text = listOf(song.title, song.artist).filter(String::isNotBlank).joinToString(" · ")

        if (song.source == SongType.KG) {
            binding.songSourceTag.setText(R.string.song_comment_source_kg)
            binding.songSourceTag.setBackgroundResource(R.drawable.bg_comment_source_kg)
            binding.songSourceTag.setTextColor(ContextCompat.getColor(this, R.color.song_tag_kg_text))
        } else {
            binding.songSourceTag.setText(R.string.song_comment_source_wy)
            binding.songSourceTag.setBackgroundResource(R.drawable.bg_comment_source_wy)
            binding.songSourceTag.setTextColor(ContextCompat.getColor(this, R.color.song_tag_wy_text))
        }

        val density = resources.displayMetrics.density
        binding.commentAppBar.addOnOffsetChangedListener(AppBarLayout.OnOffsetChangedListener { appBar, verticalOffset ->
            val totalRange = appBar.totalScrollRange.coerceAtLeast(1)
            val ratio = (abs(verticalOffset).toFloat() / totalRange.toFloat()).coerceIn(0f, 1f)
            val t = ((ratio - 0.5f) / 0.4f).coerceIn(0f, 1f)
            binding.headerTitleText.alpha = 1f - t
            binding.headerTitleText.translationY = -6f * density * t
            binding.headerMiniSongContainer.alpha = t
            binding.headerMiniSongContainer.translationY = 6f * density * (1f - t)
        })

        layoutManager = LinearLayoutManager(this)
        binding.commentList.layoutManager = layoutManager
        binding.commentList.adapter = adapter
        binding.commentList.itemAnimator = null
        adapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        binding.commentList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && main.error == null && main.hasMore && !main.loading &&
                    adapter.itemCount > 0 && layoutManager.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
                    load(main)
                }
            }
        })

        binding.sortTabsContainer.isVisible = song.source == SongType.WY
        if (song.source == SongType.WY) {
            bindSortTabs()
        }
    }

    private fun bindSortTabs() {
        val tabs = listOf(
            CommentSort.RECOMMEND to binding.sortRecommend,
            CommentSort.HOT to binding.sortHot,
            CommentSort.LATEST to binding.sortLatest,
        )
        fun updateTabStyles() {
            val activeColor = ContextCompat.getColor(this, R.color.comment_accent)
            val inactiveColor = ContextCompat.getColor(this, R.color.comment_text_secondary)
            tabs.forEach { (tabSort, view) ->
                val selected = tabSort == sort
                if (selected) {
                    view.setBackgroundResource(R.drawable.bg_comment_sort_pill_active)
                    view.setTextColor(activeColor)
                    view.setTypeface(null, Typeface.BOLD)
                } else {
                    view.background = null
                    view.setTextColor(inactiveColor)
                    view.setTypeface(null, Typeface.NORMAL)
                }
            }
        }
        updateTabStyles()
        tabs.forEach { (tabSort, view: TextView) ->
            view.setOnClickListener {
                if (tabSort == sort) return@setOnClickListener
                voice?.stop()
                sort = tabSort
                updateTabStyles()
                main.job?.cancel()
                replies.values.forEach { it.job?.cancel() }
                main = Feed()
                replies.clear()
                expanded.clear()
                pendingScrollToTop = true
                binding.commentList.scrollToPosition(0)
                load(main)
            }
        }
    }

    private fun load(feed: Feed, parent: SongComment? = null) {
        if (feed.loading || (!feed.hasMore && feed.error == null)) return
        feed.loading = true
        feed.error = null
        render()
        val requestedSort = sort
        feed.job = lifecycleScope.launch {
            try {
                val id = songId ?: repository.resolveId(song).also { songId = it }
                val result = repository.read(song.source, id, requestedSort, feed.page, feed.cursor, parent)
                if (parent == null) total = result.total
                result.items.forEach { feed.comments[it.id] = it }
                feed.page++
                feed.cursor = result.cursor
                feed.hasMore = result.hasMore
            } catch (error: CancellationException) {
                throw error
            } catch (_: CommentIdentityUnavailable) {
                feed.error = R.string.song_comment_unavailable
                feed.hasMore = false
            } catch (_: Exception) {
                feed.error = R.string.song_comment_failed
            } finally {
                feed.loading = false
                if (parent == null && feed === main && feed.page == 2) pendingScrollToTop = true
                if (feed === main || parent?.let { replies[it.id] === feed } == true) render()
            }
        }
    }

    private fun toggleReplies(parent: SongComment) {
        if (!expanded.add(parent.id)) {
            expanded.remove(parent.id)
            // 若该主评已滚出视口上方，收起后将其平滑锚定回视口顶部，防止长楼中楼收起后视口跳闪
            val pos = adapter.currentList.indexOfFirst { it is CommentRow.Thread && it.comment.id == parent.id }
            if (pos >= 0) {
                val itemView = layoutManager.findViewByPosition(pos)
                if (itemView == null || itemView.top < 0) {
                    pendingAnchorCommentId = parent.id
                }
            }
            render()
            return
        }
        val feed = replies.getOrPut(parent.id, ::Feed)
        if (feed.page == 1 && !feed.loading && feed.error == null) load(feed, parent) else render()
    }

    private fun render() {
        binding.commentCountNum.text = total?.let { CommentTextFormatter.formatTotalCount(it) }.orEmpty()
        val rows = buildList<CommentRow> {
            val entries = main.comments.values.toList()
            entries.forEachIndexed { index, comment ->
                val showRepliesEntry = comment.replyCount > 0 && !(song.source == SongType.KG && comment.specialId.isEmpty())
                val isExpanded = comment.id in expanded
                val replyFeed = if (isExpanded) replies[comment.id] else null
                add(
                    CommentRow.Thread(
                        comment = comment,
                        isFirst = index == 0,
                        voice = voice?.snapshotFor(comment) ?: CommentVoiceSnapshot(durationMs = comment.durationMs ?: 0L),
                        showRepliesEntry = showRepliesEntry,
                        repliesExpanded = isExpanded,
                        replies = replyFeed?.comments?.values?.toList().orEmpty(),
                        repliesLoading = replyFeed?.loading == true,
                        repliesHasMore = replyFeed?.hasMore == true,
                        repliesError = replyFeed?.error?.let(::getString),
                    ),
                )
            }
            paginationRow(main)?.let(::add)
        }

        val scrollToTop = pendingScrollToTop
        pendingScrollToTop = false
        val anchorId = pendingAnchorCommentId
        pendingAnchorCommentId = null

        adapter.submitList(rows) {
            if (scrollToTop) {
                binding.commentList.scrollToPosition(0)
            } else if (anchorId != null) {
                val anchorPos = adapter.currentList.indexOfFirst { it is CommentRow.Thread && it.comment.id == anchorId }
                if (anchorPos >= 0) {
                    layoutManager.scrollToPositionWithOffset(anchorPos, 0)
                }
            }
        }
    }

    private fun paginationRow(feed: Feed): CommentRow? {
        if (feed.loading) return CommentRow.Status("status:main", getString(R.string.song_comment_loading))
        val label = when {
            feed.error != null -> checkNotNull(feed.error)
            feed.hasMore -> R.string.song_comment_load_more
            feed.comments.isEmpty() -> R.string.song_comment_empty
            else -> return null
        }
        val action: (() -> Unit)? = if (feed.hasMore || feed.error != null) ({ load(feed) }) else null
        return CommentRow.FooterAction("page:main", getString(label), onClick = action)
    }

    companion object {
        fun supports(song: SongInfo?) = song?.type == SongType.KG || song?.type == SongType.WY

        fun start(activity: BaseActivity, song: SongInfo) {
            if (!supports(song)) return
            activity.startActivity(
                Intent(activity, SongCommentsActivity::class.java)
                    .putExtra("source", song.type.name)
                    .putExtra("id", song.id)
                    .putExtra("mixId", song.kgMixSongId)
                    .putExtra("title", song.name)
                    .putExtra("artist", song.artist)
                    .putExtra("cover", song.coverUrl),
            )
            AppActivityTransitions.applyForward(activity)
        }
    }
}
