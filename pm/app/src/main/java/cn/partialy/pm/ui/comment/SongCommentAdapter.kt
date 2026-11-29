package cn.partialy.pm.ui.comment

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
import cn.partialy.pm.network.comment.SongComment
import coil.load
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

sealed interface CommentRow {
    val key: String

    data class Entry(val comment: SongComment, val parentId: String? = null) : CommentRow {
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

class SongCommentAdapter : ListAdapter<CommentRow, RecyclerView.ViewHolder>(object : DiffUtil.ItemCallback<CommentRow>() {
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
            0 -> EntryHolder(parent.context)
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

    private class EntryHolder(private val context: Context) : RecyclerView.ViewHolder(LinearLayout(context)) {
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
            val url = comment.avatar.takeIf { it.toUri().scheme in setOf("https", "http") }
            avatar.load(url) { placeholder(R.drawable.ic_pm_icon); fallback(R.drawable.ic_pm_icon); error(R.drawable.ic_pm_icon) }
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
