package cn.partialy.pm.ui.credentialcontribution

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import coil.load
import coil.transform.CircleCropTransformation
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.PmStateMessageView
import cn.partialy.pm.ui.widget.PmTopFadingRecyclerView
import com.google.android.material.color.MaterialColors
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

internal data class FireflyRow(val key: String, val data: Any?, val bind: ((View) -> Unit)? = null, val create: () -> View)

/** Single purpose screen adapter; common controls are supplied by the PM widget library. */
internal class FireflyRowsAdapter : RecyclerView.Adapter<FireflyRowsAdapter.Holder>() {
    private var rows = emptyList<FireflyRow>()
    class Holder(val root: FrameLayout) : RecyclerView.ViewHolder(root) {
        var rowKey: String? = null
    }
    override fun getItemCount() = rows.size
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        FrameLayout(parent.context).apply { layoutParams = RecyclerView.LayoutParams(-1, -2) }
    )
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val row = rows[position]
        val current = holder.root.getChildAt(0)
        if (holder.rowKey == row.key && current != null && row.bind != null) {
            row.bind.invoke(current)
        } else {
            holder.root.removeAllViews()
            holder.root.addView(row.create(), FrameLayout.LayoutParams(-1, -2))
        }
        holder.rowKey = row.key
    }
    override fun onViewRecycled(holder: Holder) {
        holder.rowKey = null
        holder.root.removeAllViews()
        super.onViewRecycled(holder)
    }
    fun submit(next: List<FireflyRow>) {
        val previous = rows
        val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
            override fun getOldListSize() = previous.size
            override fun getNewListSize() = next.size
            override fun areItemsTheSame(old: Int, new: Int) = previous[old].key == next[new].key
            override fun areContentsTheSame(old: Int, new: Int) = previous[old].data == next[new].data
        }, false)
        rows = next
        diff.dispatchUpdatesTo(this)
    }
}

internal class FireflyUi(private val context: Context) {
    val accent = color(R.color.firefly_accent)
    val secondary = color(R.color.text_secondary)
    val primary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.BLACK)
    fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
    fun color(res: Int) = ContextCompat.getColor(context, res)
    fun text(value: CharSequence, size: Float = 14f, bold: Boolean = false, color: Int = primary) =
        TextView(context).apply {
            text = value; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    fun row() = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun LinearLayout.addWeighted(view: View, height: Int = -2) =
        addView(view, LinearLayout.LayoutParams(0, height, 1f))
    fun recycler(adapter: RecyclerView.Adapter<*>) = PmTopFadingRecyclerView(context).apply {
        layoutParams = ViewGroup.LayoutParams(-1, -1)
        layoutManager = LinearLayoutManager(context)
        setPadding(dp(16), dp(6), dp(16), dp(14))
        clipToPadding = false
        itemAnimator = null
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        this.adapter = adapter
    }
    fun round(fill: Int, radius: Int = 12, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat(); setColor(fill)
        if (stroke != Color.TRANSPARENT) setStroke(dp(1), stroke)
    }
    fun pill(value: String, fill: Int = color(R.color.firefly_soft), ink: Int = accent) =
        text(value, 11f, true, ink).apply {
            gravity = Gravity.CENTER; setPadding(dp(7), dp(3), dp(7), dp(3))
            background = round(fill, 12)
        }
    fun action(value: String, danger: Boolean = false, click: () -> Unit) =
        pill(value, if (danger) 0x19E11D48 else color(R.color.firefly_soft),
            if (danger) 0xFFE11D48.toInt() else accent).apply {
            minHeight = dp(36); minWidth = dp(48); isClickable = true; isFocusable = true
            setOnClickListener { click() }
        }
    fun section(title: String, meta: String = "", barColor: Int = color(R.color.firefly_bright)) =
        row().apply {
            setPadding(0, dp(14), 0, dp(8))
            addView(View(context).apply { background = round(barColor, 3) },
                LinearLayout.LayoutParams(dp(4), dp(14)).apply { marginEnd = dp(7) })
            addWeighted(text(title, 15f, true))
            if (meta.isNotBlank()) addView(text(meta, 11f, color = secondary))
        }
    fun hint(value: String) = text(value, 12f, color = secondary).apply {
        gravity = Gravity.CENTER; setPadding(dp(8), dp(14), dp(8), dp(16))
    }
    fun state(message: String, error: Boolean = false, actionText: String? = null, action: (() -> Unit)? = null) =
        column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(10), dp(20), dp(10), dp(20))
            addView(PmStateMessageView(context).apply {
                text = message
                stateKind = if (error) PmStateKind.ERROR else PmStateKind.LIST_EMPTY
            }, LinearLayout.LayoutParams(-1, -2))
            if (actionText != null && action != null) addView(this@FireflyUi.action(actionText, click = action),
                LinearLayout.LayoutParams(-2, dp(40)).apply { topMargin = dp(12) })
        }
    fun loading() = row().apply {
        gravity = Gravity.CENTER; setPadding(0, dp(20), 0, dp(20))
        addView(PmLoadingAnimationView(context), LinearLayout.LayoutParams(dp(52), dp(52)))
    }
    fun avatar(size: Int, url: String? = null) = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        load(url ?: R.drawable.ic_pm_icon) {
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
            transformations(CircleCropTransformation())
        }
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    fun sourceTag(source: String): View = FireflySourceSegments.tag(context, source).apply {
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) }
    }
    fun number(value: Number): String = NumberFormat.getNumberInstance(Locale.CHINA).apply {
        maximumFractionDigits = 4
    }.format(value)
    fun date(value: Long?): String = value?.takeIf { it > 0 }?.let {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }.format(Date(it))
    }.orEmpty()
    fun decision(value: String) = when (value) {
        "approved" -> "审核通过"; "pending" -> "待审核"; "rejected" -> "未通过"; "expired" -> "已过期"
        "no_vip" -> "未开通会员"; "withdrawn" -> "已撤回"; "granted" -> "已发放"
        "zero" -> "无奖励"; "skipped" -> "已跳过"; "failed" -> "失败"; else -> "处理中"
    }
}
