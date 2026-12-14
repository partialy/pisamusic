package cn.partialy.pm.ui.comment

import cn.partialy.pm.ui.widget.PmStateKind
import android.animation.ObjectAnimator
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPlaylistDetailStatusBinding
import cn.partialy.pm.databinding.ItemSongCommentReplyBinding
import cn.partialy.pm.databinding.ItemSongCommentThreadBinding
import cn.partialy.pm.network.comment.CommentImage
import cn.partialy.pm.network.comment.CommentMedia
import cn.partialy.pm.network.comment.SongComment
import cn.partialy.pm.network.comment.isByThreadOwner
import cn.partialy.pm.network.comment.isReplyToThreadOwner
import cn.partialy.pm.player.CommentVoiceSnapshot
import cn.partialy.pm.player.CommentVoiceState
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.PreviewImageItem
import coil.dispose
import coil.load
import coil.request.CachePolicy
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.shape.ShapeAppearanceModel

sealed interface CommentRow {
    val key: String

    data class Thread(
        val comment: SongComment,
        val isFirst: Boolean,
        val voice: CommentVoiceSnapshot,
        val showRepliesEntry: Boolean,
        val repliesExpanded: Boolean,
        val replies: List<SongComment>,
        val repliesLoading: Boolean,
        val repliesHasMore: Boolean,
        val repliesError: String?,
        val interactive: Boolean = false,
        val allowLike: Boolean = false,
    ) : CommentRow {
        override val key: String = "thread:${comment.id}"
    }

    data class FooterAction(
        override val key: String,
        val label: String,
        val onClick: (() -> Unit)? = null,
    ) : CommentRow

    data class Status(
        override val key: String,
        val label: String,
        val illustration: PmStateKind? = null,
        val onRetry: (() -> Unit)? = null,
    ) : CommentRow
}

class SongCommentAdapter(
    private val showReplyTotal: Boolean = false,
    private val onVoice: (SongComment) -> Unit = {},
    private val onToggleReplies: (SongComment) -> Unit = {},
    private val onLoadMoreReplies: (SongComment) -> Unit = {},
    private val onReply: (SongComment, SongComment) -> Unit = { _, _ -> },
    private val onDelete: (SongComment, SongComment) -> Unit = { _, _ -> },
    private val onLike: (SongComment, SongComment) -> Unit = { _, _ -> },
) : ListAdapter<CommentRow, RecyclerView.ViewHolder>(DIFF_CALLBACK) {

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is CommentRow.Thread -> VIEW_TYPE_THREAD
        is CommentRow.FooterAction -> VIEW_TYPE_ACTION
        is CommentRow.Status -> VIEW_TYPE_STATUS
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_THREAD -> ThreadHolder(
                binding = ItemSongCommentThreadBinding.inflate(inflater, parent, false),
                showReplyTotal = showReplyTotal,
                onVoice = onVoice,
                onToggleReplies = onToggleReplies,
                onLoadMoreReplies = onLoadMoreReplies,
                onReply = onReply, onDelete = onDelete, onLike = onLike,
            )
            VIEW_TYPE_STATUS -> StatusHolder(
                ItemPlaylistDetailStatusBinding.inflate(inflater, parent, false),
            )
            else -> ActionHolder(parent.context)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is ThreadHolder -> holder.bindFull(getItem(position) as CommentRow.Thread)
            is ActionHolder -> holder.bind(getItem(position) as CommentRow.FooterAction)
            is StatusHolder -> holder.bind(getItem(position) as CommentRow.Status)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        if (payloads.isEmpty() || holder !is ThreadHolder) {
            super.onBindViewHolder(holder, position, payloads)
            return
        }
        val row = getItem(position) as CommentRow.Thread
        var voiceOnly = false
        var repliesOnly = false
        payloads.forEach { payload ->
            when (payload) {
                PAYLOAD_VOICE -> voiceOnly = true
                PAYLOAD_REPLIES -> repliesOnly = true
                PAYLOAD_VOICE_AND_REPLIES -> {
                    voiceOnly = true
                    repliesOnly = true
                }
            }
        }
        if (voiceOnly) holder.bindVoice(row.comment, row.voice)
        if (repliesOnly) holder.bindReplies(row)
        if (!voiceOnly && !repliesOnly) holder.bindFull(row)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is ThreadHolder) holder.recycle()
        super.onViewRecycled(holder)
    }

    private class ThreadHolder(
        private val binding: ItemSongCommentThreadBinding,
        private val showReplyTotal: Boolean,
        private val onVoice: (SongComment) -> Unit,
        private val onToggleReplies: (SongComment) -> Unit,
        private val onLoadMoreReplies: (SongComment) -> Unit,
        private val onReply: (SongComment, SongComment) -> Unit,
        private val onDelete: (SongComment, SongComment) -> Unit,
        private val onLike: (SongComment, SongComment) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        private val context: Context = binding.root.context
        private var boundAvatarUrl: String? = null
        private var boundImages: List<CommentImage>? = null
        private var loadingAnimator: ObjectAnimator? = null
        private val replyRowPool = mutableListOf<ReplyRowHolder>()

        fun bindFull(row: CommentRow.Thread) {
            val comment = row.comment
            binding.topDivider.isVisible = !row.isFirst

            binding.authorName.text = comment.author.ifBlank { context.getString(R.string.song_comment_anonymous) }
            binding.commentTime.text = CommentTextFormatter.formatCommentTime(comment.time)
            binding.likeCount.text = CommentTextFormatter.formatLikes(comment.likes)
            binding.likeContainer.contentDescription = context.getString(R.string.song_comment_likes, comment.likes)
            bindWriteActions(binding.threadWriteActions, binding.threadReplyAction, binding.threadDeleteAction, binding.threadLikeAction,
                row.interactive, row.allowLike, comment, comment, onReply, onDelete, onLike)

            if (comment.content.isNotEmpty()) {
                binding.commentBody.isVisible = true
                binding.commentBody.text = CommentTextFormatter.buildCommentSpannable(
                    context = context,
                    rawContent = comment.content,
                    isReply = false,
                )
            } else {
                binding.commentBody.isVisible = false
            }

            bindAvatar(comment.avatar)
            bindImages(comment.images)
            bindVoice(comment, row.voice)
            bindReplies(row)
        }

        private fun bindAvatar(rawUrl: String) {
            val url = rawUrl.takeIf { it.isNotBlank() && it.toUri().scheme in HTTP_SCHEMES }
            if (url == boundAvatarUrl) return
            boundAvatarUrl = url
            if (url == null) {
                binding.avatarView.dispose()
                binding.avatarView.setImageDrawable(null)
            } else {
                binding.avatarView.load(url) {
                    placeholder(R.drawable.bg_comment_avatar_placeholder)
                    error(R.drawable.bg_comment_avatar_placeholder)
                    fallback(R.drawable.bg_comment_avatar_placeholder)
                }
            }
        }

        private fun bindImages(items: List<CommentImage>?) {
            val safeItems = items.orEmpty().mapNotNull { img ->
                CommentMedia.normalize(img.url, voice = false)?.let { safeUrl ->
                    img.copy(url = safeUrl)
                }
            }
            binding.imagesContainer.isVisible = safeItems.isNotEmpty()
            if (safeItems == boundImages) return
            boundImages = safeItems
            disposeThumbnails()

            if (safeItems.isEmpty()) return
            val previewItems = safeItems.map { PreviewImageItem(it.url, it.width, it.height) }
            val mediaLoader = CommentMedia.imageLoader(context)
            val isSingle = safeItems.size == 1
            val widthPx = context.dp(if (isSingle) 152 else 82)
            val heightPx = context.dp(if (isSingle) 114 else 82)
            val cornerPx = context.dp(10).toFloat()
            val gapPx = context.dp(6)

            var globalIndex = 0
            safeItems.chunked(3).forEachIndexed { lineIndex, group ->
                val line = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                group.forEachIndexed { colIndex, img ->
                    val targetIndex = globalIndex++
                    val thumb = ShapeableImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        shapeAppearanceModel = ShapeAppearanceModel.builder()
                            .setAllCornerSizes(cornerPx)
                            .build()
                        setBackgroundColor(ContextCompat.getColor(context, R.color.comment_surface_card))
                        contentDescription = "查看评论图片"
                        load(img.url, mediaLoader) {
                            size(if (isSingle) 480 else 240)
                            diskCachePolicy(CachePolicy.DISABLED)
                            placeholder(R.color.comment_surface_card)
                            error(R.drawable.ic_pm_icon)
                        }
                        setOnClickListener {
                            ImagePreviewDialog.show(
                                context = context,
                                items = previewItems,
                                initialIndex = targetIndex,
                                title = "评论图片",
                                imageLoader = mediaLoader,
                                maxSizePx = 1600,
                                disableDiskCache = true,
                            )
                        }
                    }
                    line.addView(
                        thumb,
                        LinearLayout.LayoutParams(widthPx, heightPx).apply {
                            if (colIndex > 0) marginStart = gapPx
                        },
                    )
                }
                binding.imagesContainer.addView(
                    line,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        if (lineIndex > 0) topMargin = gapPx
                    },
                )
            }
        }

        fun bindVoice(comment: SongComment, voice: CommentVoiceSnapshot) {
            val hasAudio = comment.audioUrl != null
            binding.voiceContainer.isVisible = hasAudio
            if (!hasAudio) {
                stopLoadingAnim()
                return
            }

            val isPlaying = voice.state == CommentVoiceState.PLAYING
            val isActive = isPlaying || voice.state == CommentVoiceState.PAUSED
            val totalStr = CommentTextFormatter.formatDurationSec(voice.durationMs.takeIf { it > 0 } ?: comment.durationMs)
            val timeStr = if (isActive && (voice.durationMs > 0 || comment.durationMs != null)) {
                "${CommentTextFormatter.formatPositionSec(voice.positionMs)} / $totalStr"
            } else {
                totalStr
            }

            binding.voicePill.setBackgroundResource(
                if (isPlaying) R.drawable.bg_comment_voice_pill_playing else R.drawable.bg_comment_voice_pill,
            )
            val textColor = ContextCompat.getColor(
                context,
                if (isPlaying) R.color.comment_accent else R.color.comment_text_primary,
            )
            binding.voiceTimeText.setTextColor(textColor)
            binding.voiceTimeText.text = when (voice.state) {
                CommentVoiceState.LOADING -> "$totalStr · ${context.getString(R.string.song_comment_voice_loading)}"
                CommentVoiceState.ERROR -> "$totalStr · ${context.getString(R.string.song_comment_voice_error)}"
                else -> timeStr
            }

            binding.voiceWaveView.setPlaying(isPlaying, textColor)

            val iconId = when (voice.state) {
                CommentVoiceState.PLAYING -> R.drawable.ic_pause_24
                CommentVoiceState.LOADING -> R.drawable.ic_loading_loop_24
                else -> R.drawable.ic_play_24
            }
            binding.voicePlayIcon.setImageResource(iconId)
            if (voice.state == CommentVoiceState.LOADING) {
                startLoadingAnim()
            } else {
                stopLoadingAnim()
            }

            binding.voicePill.contentDescription = when (voice.state) {
                CommentVoiceState.PLAYING -> "暂停语音"
                CommentVoiceState.LOADING -> "取消加载"
                else -> "播放语音"
            }
            binding.voicePill.setOnClickListener { onVoice(comment) }

            val transcript = comment.transcript?.trim().orEmpty()
            binding.voiceTranscriptCard.isVisible = transcript.isNotEmpty()
            if (transcript.isNotEmpty()) {
                val tag = context.getString(R.string.song_comment_transcript_tag)
                val ssb = SpannableStringBuilder("$tag $transcript")
                ssb.setSpan(
                    ForegroundColorSpan(ContextCompat.getColor(context, R.color.comment_text_tertiary)),
                    0,
                    tag.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                binding.voiceTranscriptText.text = ssb
            }
        }

        fun bindReplies(row: CommentRow.Thread) {
            val parent = row.comment
            binding.repliesSlot.isVisible = row.showRepliesEntry
            if (!row.showRepliesEntry) return

            if (!row.repliesExpanded) {
                binding.expandTrigger.isVisible = true
                binding.repliesBox.isVisible = false
                val label = if (showReplyTotal) R.string.song_comment_replies_total_hint
                    else R.string.song_comment_expand_replies
                binding.expandTriggerText.text = context.getString(label, parent.replyCount)
                binding.expandTrigger.setOnClickListener { onToggleReplies(parent) }
                return
            }

            binding.expandTrigger.isVisible = false
            binding.repliesBox.isVisible = true

            val replies = row.replies
            val container = binding.repliesListContainer
            while (container.childCount > replies.size) {
                val lastIdx = container.childCount - 1
                container.removeViewAt(lastIdx)
                replyRowPool.getOrNull(lastIdx)?.recycle()
                if (lastIdx < replyRowPool.size) replyRowPool.removeAt(lastIdx)
            }
            val inflater = LayoutInflater.from(context)
            replies.forEachIndexed { index, reply ->
                val holder = if (index < replyRowPool.size) {
                    replyRowPool[index]
                } else {
                    val itemBinding = ItemSongCommentReplyBinding.inflate(inflater, container, false)
                    val newHolder = ReplyRowHolder(itemBinding)
                    replyRowPool.add(newHolder)
                    container.addView(itemBinding.root)
                    newHolder
                }
                holder.bind(reply = reply, parent = parent, isFirst = index == 0)
                holder.bindActions(row.interactive,row.allowLike,reply,parent,onReply,onDelete,onLike)
            }

            binding.repliesLoadingRow.isVisible = row.repliesLoading
            val emptyOrError = when {
                row.repliesLoading -> null
                !row.repliesError.isNullOrEmpty() -> row.repliesError
                replies.isEmpty() && !row.repliesHasMore -> context.getString(R.string.song_comment_empty_replies)
                else -> null
            }
            binding.repliesEmptyOrErrorText.isVisible = emptyOrError != null
            if (emptyOrError != null) {
                binding.repliesEmptyOrErrorText.text = emptyOrError
                binding.repliesEmptyOrErrorText.setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (!row.repliesError.isNullOrEmpty()) R.color.comment_accent else R.color.comment_text_tertiary,
                    ),
                )
                binding.repliesEmptyOrErrorText.setOnClickListener(
                    if (!row.repliesError.isNullOrEmpty()) View.OnClickListener { onLoadMoreReplies(parent) } else null,
                )
            } else {
                binding.repliesEmptyOrErrorText.setOnClickListener(null)
            }

            val canLoadMore = !row.repliesLoading && row.repliesHasMore && row.repliesError == null
            binding.loadMoreRepliesBtn.isVisible = canLoadMore
            binding.loadMoreRepliesText.setText(R.string.song_comment_more_replies_short)
            binding.loadMoreRepliesBtn.setOnClickListener { onLoadMoreReplies(parent) }

            binding.repliesCountHint.isVisible = row.repliesExpanded && !row.repliesHasMore &&
                !row.repliesLoading && row.repliesError == null && replies.isNotEmpty()
            if (binding.repliesCountHint.isVisible) {
                binding.repliesCountHint.text = if (showReplyTotal && replies.size < parent.replyCount) {
                    context.getString(R.string.song_comment_replies_visible_count, replies.size, parent.replyCount)
                } else {
                    context.getString(R.string.song_comment_replies_total_hint, parent.replyCount)
                }
            }

            binding.collapseRepliesBtn.isVisible = row.repliesExpanded
            binding.collapseRepliesBtn.setOnClickListener { onToggleReplies(parent) }
        }

        fun recycle() {
            stopLoadingAnim()
            binding.avatarView.dispose()
            boundAvatarUrl = null
            disposeThumbnails()
            boundImages = null
            replyRowPool.forEach { it.recycle() }
        }

        private fun disposeThumbnails() {
            for (i in 0 until binding.imagesContainer.childCount) {
                val line = binding.imagesContainer.getChildAt(i) as? LinearLayout ?: continue
                for (j in 0 until line.childCount) {
                    (line.getChildAt(j) as? ImageView)?.dispose()
                }
            }
            binding.imagesContainer.removeAllViews()
        }

        private fun startLoadingAnim() {
            if (loadingAnimator?.isRunning == true) return
            loadingAnimator = ObjectAnimator.ofFloat(binding.voicePlayIcon, View.ROTATION, 0f, 360f).apply {
                duration = 1200L
                repeatCount = ObjectAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        }

        private fun stopLoadingAnim() {
            loadingAnimator?.cancel()
            loadingAnimator = null
            binding.voicePlayIcon.rotation = 0f
        }
    }

    private class ReplyRowHolder(
        private val binding: ItemSongCommentReplyBinding,
    ) {
        private val context: Context = binding.root.context
        private var boundKey: String? = null
        private var boundAvatarUrl: String? = null

        fun bind(reply: SongComment, parent: SongComment, isFirst: Boolean) {
            binding.replyTopDivider.isVisible = !isFirst
            val isOp = reply.isByThreadOwner(parent)
            val repliesToOwner = reply.isReplyToThreadOwner(parent)
            val snapshotKey = "${reply.id}|${reply.author}|${reply.content}|${reply.time}|${reply.likes}|${reply.replyTo.orEmpty()}|$isOp|$repliesToOwner"
            if (snapshotKey != boundKey) {
                boundKey = snapshotKey
                val author = reply.author.ifBlank { context.getString(R.string.song_comment_anonymous) }
                binding.replyAuthorName.text = author
                binding.replyOpBadge.isVisible = isOp
                binding.replyLikeCount.text = CommentTextFormatter.formatLikes(reply.likes)
                binding.replyTime.isVisible = reply.time.isNotBlank()
                binding.replyTime.text = CommentTextFormatter.formatCommentTime(reply.time)
                binding.replyBody.text = CommentTextFormatter.buildCommentSpannable(
                    context = context,
                    rawContent = reply.content,
                    repliesToOwner = repliesToOwner,
                    explicitReplyTo = reply.replyTo,
                    isReply = true,
                )
            }

            val url = reply.avatar.takeIf { it.isNotBlank() && it.toUri().scheme in HTTP_SCHEMES }
            if (url != boundAvatarUrl) {
                boundAvatarUrl = url
                if (url == null) {
                    binding.replyAvatarView.dispose()
                    binding.replyAvatarView.setImageDrawable(null)
                } else {
                    binding.replyAvatarView.load(url) {
                        placeholder(R.drawable.bg_comment_avatar_placeholder)
                        error(R.drawable.bg_comment_avatar_placeholder)
                        fallback(R.drawable.bg_comment_avatar_placeholder)
                    }
                }
            }
        }

        fun bindActions(interactive:Boolean, allowLike:Boolean, reply:SongComment,parent:SongComment,
            onReply:(SongComment,SongComment)->Unit,onDelete:(SongComment,SongComment)->Unit,onLike:(SongComment,SongComment)->Unit) {
            bindWriteActions(binding.floorWriteActions,binding.floorReplyAction,binding.floorDeleteAction,binding.floorLikeAction,
                interactive,allowLike,parent,reply,onReply,onDelete,onLike)
        }
        fun recycle() {
            binding.replyAvatarView.dispose()
            boundAvatarUrl = null
            boundKey = null
        }
    }

    private class ActionHolder(private val context: Context) : RecyclerView.ViewHolder(TextView(context)) {
        private val text = itemView as TextView

        init {
            text.layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            text.minHeight = context.dp(46)
            text.gravity = Gravity.CENTER
            text.textSize = 13f
            text.setPadding(context.dp(16), context.dp(12), context.dp(16), context.dp(12))
        }

        fun bind(action: CommentRow.FooterAction) {
            text.text = action.label
            val color = if (action.onClick != null) R.color.comment_accent else R.color.comment_text_tertiary
            text.setTextColor(ContextCompat.getColor(context, color))
            text.setOnClickListener(action.onClick?.let { run -> View.OnClickListener { run() } })
            text.isClickable = action.onClick != null
            text.isFocusable = action.onClick != null
        }
    }

    private class StatusHolder(
        private val binding: ItemPlaylistDetailStatusBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(status: CommentRow.Status) {
            binding.statusProgressBar.isVisible = status.illustration == null
            binding.statusIllustration.isVisible = status.illustration != null
            status.illustration?.let { binding.statusIllustration.stateKind = it }
            binding.statusTextView.text = status.label
            binding.statusRetryButton.isVisible = status.onRetry != null
            binding.statusRetryButton.setOnClickListener { status.onRetry?.invoke() }
        }
    }

    private companion object {
        private const val VIEW_TYPE_THREAD = 0
        private const val VIEW_TYPE_ACTION = 1
        private const val VIEW_TYPE_STATUS = 2

        private const val PAYLOAD_VOICE = 1
        private const val PAYLOAD_REPLIES = 2
        private const val PAYLOAD_VOICE_AND_REPLIES = 3

        private val HTTP_SCHEMES = setOf("http", "https")

        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<CommentRow>() {
            override fun areItemsTheSame(oldItem: CommentRow, newItem: CommentRow): Boolean =
                oldItem.key == newItem.key

            override fun areContentsTheSame(oldItem: CommentRow, newItem: CommentRow): Boolean =
                oldItem == newItem

            override fun getChangePayload(oldItem: CommentRow, newItem: CommentRow): Any? {
                if (oldItem !is CommentRow.Thread || newItem !is CommentRow.Thread) return null
                if (oldItem.comment != newItem.comment ||
                    oldItem.isFirst != newItem.isFirst ||
                    oldItem.showRepliesEntry != newItem.showRepliesEntry || oldItem.interactive != newItem.interactive || oldItem.allowLike != newItem.allowLike
                ) {
                    return null
                }
                val voiceChanged = oldItem.voice != newItem.voice
                val repliesChanged = oldItem.repliesExpanded != newItem.repliesExpanded ||
                    oldItem.replies != newItem.replies ||
                    oldItem.repliesLoading != newItem.repliesLoading ||
                    oldItem.repliesHasMore != newItem.repliesHasMore ||
                    oldItem.repliesError != newItem.repliesError

                return when {
                    voiceChanged && repliesChanged -> PAYLOAD_VOICE_AND_REPLIES
                    voiceChanged -> PAYLOAD_VOICE
                    repliesChanged -> PAYLOAD_REPLIES
                    else -> null
                }
            }
        }
    }
}

private fun bindWriteActions(container: View, reply: TextView, delete: TextView, like: TextView,
    interactive:Boolean, allowLike:Boolean, root:SongComment, target:SongComment,
    onReply:(SongComment,SongComment)->Unit,onDelete:(SongComment,SongComment)->Unit,onLike:(SongComment,SongComment)->Unit) {
    container.isVisible = interactive
    delete.isVisible = interactive && target.ownedByMe == true
    like.isVisible = interactive && allowLike && target.likedByMe != null
    like.setText(if(target.likedByMe == true) R.string.song_comment_unlike else R.string.song_comment_like)
    reply.setOnClickListener { onReply(root,target) }
    delete.setOnClickListener { onDelete(root,target) }
    like.setOnClickListener { onLike(root,target) }
}

internal fun Context.dp(value: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
