package cn.partialy.pm.activity

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.player.CommentVoicePlayer
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.ui.message.PmMessage
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivitySongCommentsBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.comment.CommentIdentityUnavailable
import cn.partialy.pm.network.comment.CommentSong
import cn.partialy.pm.network.comment.CommentSort
import cn.partialy.pm.network.comment.SongComment
import cn.partialy.pm.network.comment.SongCommentRepository
import cn.partialy.pm.ui.comment.CommentRow
import cn.partialy.pm.ui.comment.SongCommentAdapter
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import com.google.android.material.tabs.TabLayout
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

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
    private val adapter = SongCommentAdapter { voice?.toggle(it) }
    private var main = Feed()
    private val replies = mutableMapOf<String, Feed>()
    private val expanded = mutableSetOf<String>()
    private var songId: String? = null
    private var total: Long? = null
    private var sort = CommentSort.RECOMMEND
    private var pendingScrollToTop = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val source = intent.getStringExtra("source")?.let { key -> SongType.entries.find { it.name == key } }
        val id = intent.getStringExtra("id")
        if (id.isNullOrBlank() || source !in setOf(SongType.KG, SongType.WY)) {
            finish()
            return
        }
        song = CommentSong(
            checkNotNull(source), id, intent.getStringExtra("mixId"),
            intent.getStringExtra("title").orEmpty(), intent.getStringExtra("artist").orEmpty(),
            intent.getStringExtra("cover").orEmpty(),
        )
        sort = CommentSort.entries.getOrElse(savedInstanceState?.getInt("sort") ?: 0) { CommentSort.RECOMMEND }
        binding = ActivitySongCommentsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        voice = CommentVoicePlayer(this, lifecycleScope, musicController,
            inRoom = { listenTogetherManager.state.value.let { it.enabled || it.joining } },
            onState = { if (!isDestroyed && ::binding.isInitialized) render() },
            onBlocked = { PmMessage.info(this, it) })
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
        binding.headerBar.setNavigationOnClickListener { finish() }
        binding.songLabel.text = listOf(song.title, song.artist).filter(String::isNotBlank).joinToString(" · ")
        binding.songCover.load(SongCoverUrl.getSongCover(song.source, song.cover).ifBlank { null }) {
            fallback(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
        }
        val layout = LinearLayoutManager(this)
        binding.commentList.layoutManager = layout
        binding.commentList.adapter = adapter
        binding.commentList.itemAnimator = null
        adapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        binding.commentList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && main.error == null && main.hasMore && !main.loading &&
                    adapter.itemCount > 0 && layout.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
                    load(main)
                }
            }
        })
        binding.commentSort.isVisible = song.source == SongType.WY
        if (song.source != SongType.WY) return
        val labels = listOf(R.string.song_comment_recommend, R.string.song_comment_hot, R.string.song_comment_latest)
        labels.forEachIndexed { index, label ->
            binding.commentSort.addTab(binding.commentSort.newTab().setText(label), index == sort.ordinal)
        }
        binding.commentSort.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                val next = CommentSort.entries[tab.position]
                if (next == sort) return
                voice?.stop()
                sort = next
                main.job?.cancel()
                replies.values.forEach { it.job?.cancel() }
                main = Feed()
                replies.clear()
                expanded.clear()
                pendingScrollToTop = true
                binding.commentList.scrollToPosition(0)
                load(main)
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun load(feed: Feed, parent: SongComment? = null) {
        if (feed.loading || !feed.hasMore) return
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
                // 首屏数据落位后归位一次；后续翻页不归位，避免把用户滚回去。
                if (parent == null && feed === main && feed.page == 2) pendingScrollToTop = true
                if (feed === main || parent?.let { replies[it.id] === feed } == true) render()
            }
        }
    }

    private fun toggleReplies(parent: SongComment) {
        if (!expanded.add(parent.id)) {
            expanded.remove(parent.id)
            render()
            return
        }
        val feed = replies.getOrPut(parent.id, ::Feed)
        if (feed.page == 1 && !feed.loading && feed.error == null) load(feed, parent) else render()
    }

    private fun render() {
        binding.commentCount.text = total?.let { getString(R.string.song_comment_count, it) }
            ?: getString(R.string.song_comment_count_pending)
        val rows = buildList<CommentRow> {
            main.comments.values.forEach { comment ->
                add(CommentRow.Entry(comment, voiceState = voice?.stateFor(comment) ?: cn.partialy.pm.player.CommentVoiceState.IDLE))
                if (comment.replyCount <= 0 || song.source == SongType.KG && comment.specialId.isEmpty()) return@forEach
                val key = comment.id
                if (key in expanded) {
                    replies[key]?.let { feed ->
                        feed.comments.values.forEach { add(CommentRow.Entry(it, key)) }
                        paginationRow(feed, comment)?.let(::add)
                    }
                    add(CommentRow.Action("collapse:$key", getString(R.string.song_comment_collapse_replies), nested = true) { toggleReplies(comment) })
                } else {
                    add(CommentRow.Action("expand:$key", getString(R.string.song_comment_expand_replies, comment.replyCount), nested = true) { toggleReplies(comment) })
                }
            }
            paginationRow(main)?.let(::add)
        }
        val scrollToTop = pendingScrollToTop
        pendingScrollToTop = false
        adapter.submitList(rows) {
            if (scrollToTop) binding.commentList.scrollToPosition(0)
        }
    }

    private fun paginationRow(feed: Feed, parent: SongComment? = null): CommentRow? {
        val scope = parent?.id.orEmpty()
        // 加载态与分页态必须用不同 key，否则 DiffUtil 会把首行判成 MOVE 到末尾、带偏列表锚点。
        if (feed.loading) return CommentRow.Status("status:$scope", getString(R.string.song_comment_loading))
        val label = when {
            feed.error != null -> checkNotNull(feed.error)
            feed.hasMore -> if (parent == null) R.string.song_comment_load_more else R.string.song_comment_more_replies
            feed.comments.isEmpty() -> if (parent == null) R.string.song_comment_empty else R.string.song_comment_empty_replies
            else -> return null
        }
        val action: (() -> Unit)? = if (feed.hasMore) ({ load(feed, parent) }) else null
        return CommentRow.Action("page:$scope", getString(label), nested = parent != null, onClick = action)
    }

    companion object {
        fun supports(song: SongInfo?) = song?.type == SongType.KG || song?.type == SongType.WY

        fun start(activity: BaseActivity, song: SongInfo) {
            if (!supports(song)) return
            activity.startActivity(Intent(activity, SongCommentsActivity::class.java)
                .putExtra("source", song.type.name).putExtra("id", song.id).putExtra("mixId", song.kgMixSongId)
                .putExtra("title", song.name).putExtra("artist", song.artist).putExtra("cover", song.coverUrl))
            AppActivityTransitions.applyForward(activity)
        }
    }
}
