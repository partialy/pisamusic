package cn.partialy.pm.ui.comment

import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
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
import cn.partialy.pm.databinding.DialogImagePreviewBinding
import cn.partialy.pm.network.comment.CommentImage
import cn.partialy.pm.network.comment.CommentMedia
import cn.partialy.pm.player.CommentVoiceState
import coil.request.CachePolicy
import coil.dispose
import cn.partialy.pm.network.comment.SongComment
import coil.load
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

sealed interface CommentRow {
    val key: String

    data class Entry(val comment: SongComment, val parentId: String? = null,
        val voiceState: CommentVoiceState = CommentVoiceState.IDLE) : CommentRow {
        override val key = "comment:${parentId.orEmpty()}:${comment.id}"
    }

    data class Action(
        override val key: String,
        val label: String,
        val nested: Boolean = false,
        val onClick: (() -> Unit)? = null,
    ) : CommentRow

    /** 加载态状态行，复用歌单详情的旋转指示器；key 与分页行分开，避免 DiffUtil 误判为 MOVE。 */
    data class Status(
        override val key: String,
        val label: String,
    ) : CommentRow
}

class SongCommentAdapter(private val onVoice: (SongComment) -> Unit = {}) : ListAdapter<CommentRow, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<CommentRow>() {
    override fun areItemsTheSame(oldItem: CommentRow, newItem: CommentRow) = oldItem.key == newItem.key
    override fun areContentsTheSame(oldItem: CommentRow, newItem: CommentRow) = oldItem == newItem
}) {
    override fun getItemViewType(position: Int) = when (getItem(position)) {
        is CommentRow.Entry -> 0
        is CommentRow.Action -> 1
        is CommentRow.Status -> 2
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        when (viewType) {
            0 -> EntryHolder(parent.context, onVoice)
            2 -> StatusHolder(ItemPlaylistDetailStatusBinding.inflate(LayoutInflater.from(parent.context), parent, false))
            else -> ActionHolder(parent.context)
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (holder) {
            is EntryHolder -> holder.bind(getItem(position) as CommentRow.Entry)
            is ActionHolder -> holder.bind(getItem(position) as CommentRow.Action)
            is StatusHolder -> holder.bind(getItem(position) as CommentRow.Status)
        }
    }

    private class EntryHolder(private val context: Context, private val onVoice: (SongComment) -> Unit) : RecyclerView.ViewHolder(LinearLayout(context)) {
        private val row = itemView as LinearLayout
        private val avatar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, R.color.home_page_bg))
            }
            clipToOutline = true
        }
        private val name = context.label(14f, R.color.account_profile_value).apply { setTypeface(typeface, Typeface.BOLD) }
        private val meta = context.label(12f, R.color.text_secondary)
        private val body = context.label(15f, R.color.account_profile_value)
        private val images = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        private val voice = context.label(13f, R.color.account_profile_value).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(7), context.dp(12), context.dp(7))
            compoundDrawablePadding = context.dp(6)
            background = GradientDrawable().apply {
                cornerRadius = context.dp(24).toFloat()
                setColor(ContextCompat.getColor(context, R.color.home_page_bg))
                setStroke(context.dp(1), ContextCompat.getColor(context, R.color.text_secondary))
            }
        }
        private val transcript = context.label(13f, R.color.text_secondary)
        private var boundImages: List<CommentImage>? = null
        private val countFormat = NumberFormat.getIntegerInstance()
        private val likes = context.label(12f, R.color.text_secondary).apply {
            maxLines = 1
            compoundDrawablePadding = context.dp(4)
            val icon = ContextCompat.getDrawable(context, R.drawable.ic_finger_like_24)
            icon?.setBounds(0, 0, context.dp(18), context.dp(18))
            setCompoundDrawablesRelative(null, null, icon, null)
        }

        init {
            row.orientation = LinearLayout.HORIZONTAL
            row.layoutParams = RecyclerView.LayoutParams(-1, -2)
            row.addView(avatar, LinearLayout.LayoutParams(context.dp(36), context.dp(36)).apply { marginEnd = context.dp(10) })
            row.addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(LinearLayout(context).apply {
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(name)
                        addView(meta)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(likes, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
                })
                addView(body, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(5) })
                addView(images, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(5) })
                addView(voice, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(6) })
                addView(transcript, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(4) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }

        fun bind(entry: CommentRow.Entry) {
            val comment = entry.comment
            row.setPadding(context.dp(if (entry.parentId == null) 16 else 58), context.dp(12), context.dp(16), context.dp(6))
            name.text = comment.author.ifBlank { context.getString(R.string.song_comment_anonymous) }
            val time = comment.time.toLongOrNull()?.takeIf { it > 0 }?.let {
                DateFormat.getDateFormat(context).format(Date(it))
            } ?: comment.time.takeUnless { it == "0" }.orEmpty()
            meta.text = time
            likes.text = if (comment.likes < 10_000L) {
                countFormat.format(comment.likes)
            } else {
                String.format(Locale.ROOT, "%.1f", comment.likes / 10_000.0).removeSuffix(".0") + "w"
            }
            likes.contentDescription = context.getString(R.string.song_comment_likes, comment.likes)
            body.text = comment.content
            body.isVisible = comment.content.isNotEmpty()
            bindImages(comment.images)
            bindVoice(comment, entry.voiceState)
            val url = comment.avatar.takeIf { it.toUri().scheme in setOf("https", "http") }
            avatar.load(url) { placeholder(R.drawable.ic_pm_icon); fallback(R.drawable.ic_pm_icon); error(R.drawable.ic_pm_icon) }
        }

        private fun bindVoice(comment: SongComment, state: CommentVoiceState) {
            voice.isVisible = comment.audioUrl != null
            transcript.isVisible = !comment.transcript.isNullOrBlank()
            transcript.text = comment.transcript.orEmpty()
            val duration = comment.durationMs?.takeIf { it > 0 }?.let {
                val seconds = (it / 1000).coerceAtLeast(1)
                String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
            } ?: "时长未知"
            val iconId = when (state) {
                CommentVoiceState.PLAYING -> R.drawable.ic_pause_24
                CommentVoiceState.LOADING -> R.drawable.ic_loading_loop_24
                else -> R.drawable.ic_play_24
            }
            val icon = ContextCompat.getDrawable(context, iconId)?.mutate()
            icon?.setTint(ContextCompat.getColor(context, R.color.account_profile_value))
            icon?.setBounds(0, 0, context.dp(18), context.dp(18))
            (voice.compoundDrawablesRelative.firstOrNull() as? android.graphics.drawable.Animatable)?.stop()
            voice.setCompoundDrawablesRelative(icon, null, null, null)
            if (state == CommentVoiceState.LOADING) (icon as? android.graphics.drawable.Animatable)?.start()
            voice.text = when (state) {
                CommentVoiceState.LOADING -> "$duration · 加载中"
                CommentVoiceState.ERROR -> "$duration · 播放失败，重试"
                else -> duration
            }
            voice.contentDescription = when (state) {
                CommentVoiceState.PLAYING -> "暂停语音"
                CommentVoiceState.LOADING -> "取消加载"
                else -> "播放语音"
            }
            voice.setOnClickListener(if (comment.audioUrl != null) android.view.View.OnClickListener { onVoice(comment) } else null)
        }

        private fun bindImages(items: List<CommentImage>?) {
            images.isVisible = !items.isNullOrEmpty()
            if (items == boundImages) return
            boundImages = items
            for (i in 0 until images.childCount) {
                val line = images.getChildAt(i) as? LinearLayout ?: continue
                for (j in 0 until line.childCount) (line.getChildAt(j) as? ImageView)?.dispose()
            }
            images.removeAllViews()
            items.orEmpty().chunked(3).forEach { group ->
                val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                group.forEachIndexed { index, image ->
                    val safe = CommentMedia.normalize(image.url, false) ?: return@forEachIndexed
                    val thumbnail = ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = GradientDrawable().apply {
                            cornerRadius = context.dp(8).toFloat()
                            setColor(ContextCompat.getColor(context, R.color.home_page_bg))
                        }
                        clipToOutline = true
                        contentDescription = "查看评论图片"
                        load(safe, CommentMedia.imageLoader(context)) {
                            size(context.dp(84)); diskCachePolicy(CachePolicy.DISABLED)
                            placeholder(R.drawable.ic_pm_icon); error(R.drawable.ic_pm_icon)
                        }
                        setOnClickListener { previewImage(safe) }
                    }
                    line.addView(thumbnail, LinearLayout.LayoutParams(context.dp(76), context.dp(76)).apply {
                        if (index > 0) marginStart = context.dp(6)
                    })
                }
                images.addView(line, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(5) })
            }
        }

        private fun previewImage(url: String) {
            val safe = CommentMedia.normalize(url, false) ?: return
            val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
            val binding = DialogImagePreviewBinding.inflate(LayoutInflater.from(context))
            dialog.setContentView(binding.root)
            binding.dialogPreviewTitleText.text = "评论图片"
            binding.dialogPreviewImageView.load(safe, CommentMedia.imageLoader(context)) {
                size(1600); diskCachePolicy(CachePolicy.DISABLED); error(R.drawable.ic_pm_icon)
            }
            binding.dialogPreviewCloseButton.setOnClickListener { dialog.dismiss() }
            binding.dialogImagePreviewRoot.setOnClickListener { dialog.dismiss() }
            dialog.setOnDismissListener { binding.dialogPreviewImageView.dispose() }
            dialog.show()
        }
    }

    private class ActionHolder(private val context: Context) : RecyclerView.ViewHolder(context.label(14f, R.color.text_secondary)) {
        private val text = itemView as TextView

        init {
            text.layoutParams = RecyclerView.LayoutParams(-1, -2)
            text.minHeight = context.dp(44)
            text.gravity = Gravity.CENTER_VERTICAL
        }

        fun bind(action: CommentRow.Action) {
            text.text = action.label
            val color = if (action.nested && action.onClick != null) R.color.blue_selected else R.color.text_secondary
            text.setTextColor(ContextCompat.getColor(context, color))
            text.gravity = if (action.nested) Gravity.CENTER_VERTICAL else Gravity.CENTER
            text.setPaddingRelative(context.dp(if (action.nested) 60 else 16), 0, context.dp(16), 0)
            text.setOnClickListener(action.onClick?.let { run -> android.view.View.OnClickListener { run() } })
            text.isClickable = action.onClick != null
            text.isFocusable = action.onClick != null
        }
    }

    private class StatusHolder(
        private val binding: ItemPlaylistDetailStatusBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(status: CommentRow.Status) {
            binding.statusProgressBar.isVisible = true
            binding.statusTextView.text = status.label
        }
    }
}

internal fun Context.dp(value: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

private fun Context.label(size: Float, color: Int) = TextView(this).apply {
    textSize = size
    setTextColor(ContextCompat.getColor(this@label, color))
}
