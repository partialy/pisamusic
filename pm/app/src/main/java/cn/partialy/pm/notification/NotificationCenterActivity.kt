package cn.partialy.pm.notification

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.qa.QaTimeFormatter
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 原生站内通知中心页：
 * - 单层圆角卡片列表、胶囊分类筛选（全部 / 系统 / 权益 / 互动）、仅看未读切换、一键全部已读；
 * - 点击通知调用详情接口自动标记已读，并弹出 [NotificationDetailBottomSheet]（复用 PmDocRenderer）。
 */
@AndroidEntryPoint
class NotificationCenterActivity : BaseActivity() {

    @Inject
    lateinit var notificationRepository: NotificationRepository

    private var selectedCategory: String = "all"
    private var unreadOnly: Boolean = false
    private val items = mutableListOf<NotificationListItemDto>()
    private var hasMore = false
    private var loading = false
    private var loadingMore = false

    private lateinit var recyclerView: RecyclerView
    private lateinit var stateText: TextView
    private lateinit var retryBtn: TextView
    private lateinit var stateContainer: LinearLayout
    private lateinit var markAllBtn: TextView
    private lateinit var unreadToggleBtn: TextView
    private val categoryButtons = linkedMapOf<String, TextView>()
    private lateinit var adapter: NotificationAdapter

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AccountSessionStore.read(this).loggedIn) {
            LoginActivity.start(this)
            finish()
            return
        }

        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isDark, lightNavigationBarIcons = !isDark)

        val bgColor = ContextCompat.getColor(this, R.color.pm_sheet_surface)
        val primaryText = ContextCompat.getColor(this, R.color.mine_refreshed_text_primary)
        val secondaryText = ContextCompat.getColor(this, R.color.mine_refreshed_text_secondary)
        val hairline = ContextCompat.getColor(this, R.color.mine_refreshed_hairline)
        val brandColor = ContextCompat.getColor(this, R.color.mine_refreshed_brand)
        val mutedSurface = ContextCompat.getColor(this, R.color.mine_refreshed_surface_muted)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.applySystemBarsInsets { insets ->
            root.setPadding(insets.left, insets.top, insets.right, insets.bottom)
        }

        // 顶栏
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(52),
            )
        }
        val backBtn = ImageButton(this).apply {
            setImageResource(R.drawable.ic_chevron_left_24)
            setColorFilter(primaryText)
            background = null
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            setOnClickListener { finish() }
        }
        val titleTv = TextView(this).apply {
            text = "站内通知"
            textSize = 17.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(primaryText)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        }
        markAllBtn = TextView(this).apply {
            text = "全部已读"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(brandColor)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isVisible = false
            setOnClickListener { handleMarkAllRead() }
        }
        topBar.addView(backBtn)
        topBar.addView(titleTv)
        topBar.addView(markAllBtn)

        // 筛选行（胶囊分类 + 仅看未读）
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val pillGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(mutedSurface)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        val categories = listOf("all" to "全部", "system" to "系统", "benefit" to "权益", "interaction" to "互动")
        categories.forEach { (key, label) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 12.5f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                setOnClickListener {
                    if (selectedCategory != key) {
                        selectedCategory = key
                        updateFilterStyles()
                        loadNotifications(reset = true)
                    }
                }
            }
            categoryButtons[key] = btn
            pillGroup.addView(btn)
        }
        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        unreadToggleBtn = TextView(this).apply {
            text = "仅看未读"
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            setOnClickListener {
                unreadOnly = !unreadOnly
                updateFilterStyles()
                loadNotifications(reset = true)
            }
        }
        filterRow.addView(pillGroup)
        filterRow.addView(spacer)
        filterRow.addView(unreadToggleBtn)

        val divider = View(this).apply {
            setBackgroundColor(hairline)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
        }

        // 内容区域
        val contentHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        adapter = NotificationAdapter(
            onItemClick = { item -> openNotificationDetail(item) },
            onLoadMore = { loadNotifications(reset = false) },
        )
        recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@NotificationCenterActivity)
            this.adapter = this@NotificationCenterActivity.adapter
            itemAnimator = null
            clipToPadding = false
            setPadding(dp(16), dp(12), dp(16), dp(24))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        stateContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(48), dp(24), dp(48))
            isVisible = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )
        }
        stateText = TextView(this).apply {
            textSize = 13.5f
            setTextColor(secondaryText)
            gravity = Gravity.CENTER
        }
        retryBtn = TextView(this).apply {
            text = "重试"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(brandColor)
            setPadding(dp(18), dp(8), dp(18), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_brand_soft))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
            isVisible = false
            setOnClickListener { loadNotifications(reset = true) }
        }
        stateContainer.addView(stateText)
        stateContainer.addView(retryBtn)

        contentHost.addView(recyclerView)
        contentHost.addView(stateContainer)

        root.addView(topBar)
        root.addView(filterRow)
        root.addView(divider)
        root.addView(contentHost)
        setContentView(root)

        updateFilterStyles()
        loadNotifications(reset = true)
    }

    private fun updateFilterStyles() {
        val primaryText = ContextCompat.getColor(this, R.color.mine_refreshed_text_primary)
        val secondaryText = ContextCompat.getColor(this, R.color.mine_refreshed_text_secondary)
        val brandColor = ContextCompat.getColor(this, R.color.mine_refreshed_brand)
        val brandSoft = ContextCompat.getColor(this, R.color.mine_refreshed_brand_soft)
        val hairline = ContextCompat.getColor(this, R.color.mine_refreshed_hairline)
        val surface = ContextCompat.getColor(this, R.color.pm_sheet_surface)

        categoryButtons.forEach { (key, btn) ->
            val active = key == selectedCategory
            btn.setTextColor(if (active) primaryText else secondaryText)
            btn.background = if (active) {
                GradientDrawable().apply {
                    cornerRadius = dp(999).toFloat()
                    setColor(surface)
                }
            } else {
                null
            }
        }
        unreadToggleBtn.setTextColor(if (unreadOnly) brandColor else secondaryText)
        unreadToggleBtn.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(if (unreadOnly) brandSoft else Color.TRANSPARENT)
            setStroke(dp(1).coerceAtLeast(1), if (unreadOnly) brandColor else hairline)
        }
    }

    private fun loadNotifications(reset: Boolean) {
        if (reset) {
            if (loading) return
            loading = true
            if (items.isEmpty()) showState("正在加载站内通知…", showRetry = false)
        } else {
            if (loadingMore || !hasMore) return
            loadingMore = true
            adapter.setLoadingMore(true)
        }

        val offset = if (reset) 0 else items.size
        lifecycleScope.launch {
            try {
                val page = notificationRepository.listNotifications(
                    offset = offset,
                    limit = 20,
                    category = selectedCategory,
                    unreadOnly = unreadOnly,
                )
                if (reset) items.clear()
                items.addAll(page.list)
                hasMore = page.hasMore
                syncUiState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (items.isEmpty()) {
                    showState(e.message ?: "加载站内通知失败", showRetry = true)
                } else {
                    PmMessage.error(this@NotificationCenterActivity, e.message ?: "加载失败")
                }
            } finally {
                loading = false
                loadingMore = false
                adapter.setLoadingMore(false)
            }
        }
    }

    private fun syncUiState() {
        markAllBtn.isVisible = NotificationUnreadStore.count > 0
        if (items.isEmpty()) {
            showState(if (unreadOnly) "暂无未读通知" else "暂无站内通知", showRetry = false)
            adapter.submit(emptyList(), false)
        } else {
            stateContainer.isVisible = false
            recyclerView.isVisible = true
            adapter.submit(items.toList(), hasMore)
        }
    }

    private fun showState(text: String, showRetry: Boolean) {
        recyclerView.isVisible = false
        stateContainer.isVisible = true
        stateText.text = text
        retryBtn.isVisible = showRetry
    }

    private fun openNotificationDetail(item: NotificationListItemDto) {
        val wasUnread = !item.read
        lifecycleScope.launch {
            try {
                val detail = notificationRepository.getDetail(item.id, markRead = true)
                if (wasUnread) {
                    val idx = items.indexOfFirst { it.id == item.id }
                    if (idx >= 0) {
                        items[idx] = items[idx].copy(read = true, readAt = detail.readAt ?: System.currentTimeMillis())
                    }
                    NotificationUnreadStore.decrement()
                    if (unreadOnly) {
                        items.removeAll { it.id == item.id }
                    }
                    syncUiState()
                }
                if (!isFinishing && !isDestroyed) {
                    NotificationDetailBottomSheet.show(
                        activity = this@NotificationCenterActivity,
                        detail = detail,
                        onDelete = { deleteItem(detail.id) },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PmMessage.error(this@NotificationCenterActivity, e.message ?: "读取通知详情失败")
            }
        }
    }

    private fun handleMarkAllRead() {
        lifecycleScope.launch {
            try {
                val res = notificationRepository.markAllRead(selectedCategory)
                val now = System.currentTimeMillis()
                for (i in items.indices) {
                    val cur = items[i]
                    if (!cur.read && (selectedCategory == "all" || cur.category == selectedCategory)) {
                        items[i] = cur.copy(read = true, readAt = now)
                    }
                }
                if (unreadOnly) items.clear()
                syncUiState()
                PmMessage.success(
                    this@NotificationCenterActivity,
                    if (res.markedCount > 0) "已将 ${res.markedCount} 条通知标记为已读" else "当前暂无未读通知",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PmMessage.error(this@NotificationCenterActivity, e.message ?: "标记已读失败")
            }
        }
    }

    private fun deleteItem(id: String) {
        lifecycleScope.launch {
            try {
                notificationRepository.deleteNotification(id)
                items.removeAll { it.id == id }
                syncUiState()
                PmMessage.success(this@NotificationCenterActivity, "已删除通知")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PmMessage.error(this@NotificationCenterActivity, e.message ?: "删除通知失败")
            }
        }
    }

    private inner class NotificationAdapter(
        private val onItemClick: (NotificationListItemDto) -> Unit,
        private val onLoadMore: () -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var data: List<NotificationListItemDto> = emptyList()
        private var showFooter = false
        private var isLoadingMore = false

        fun submit(next: List<NotificationListItemDto>, hasMore: Boolean) {
            data = next
            showFooter = hasMore
            notifyDataSetChanged()
        }

        fun setLoadingMore(loading: Boolean) {
            isLoadingMore = loading
            if (showFooter) notifyItemChanged(data.size)
        }

        override fun getItemCount(): Int = data.size + if (showFooter) 1 else 0

        override fun getItemViewType(position: Int): Int = if (position < data.size) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            if (viewType == 1) {
                val tv = TextView(ctx).apply {
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(12), 0, dp(12))
                    layoutParams = RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }

            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(15), dp(13), dp(15), dp(13))
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(10) }
            }
            val topRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val dot = View(ctx).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#EF4444"))
                }
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
            }
            val catTag = TextView(ctx).apply {
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(7), dp(1), dp(7), dp(1))
            }
            val space = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
            val timeTv = TextView(ctx).apply {
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
            }
            topRow.addView(dot)
            topRow.addView(catTag)
            topRow.addView(space)
            topRow.addView(timeTv)

            val titleTv = TextView(ctx).apply {
                textSize = 14.5f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(7) }
            }
            val summaryTv = TextView(ctx).apply {
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp(2).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(4) }
            }
            card.addView(topRow)
            card.addView(titleTv)
            card.addView(summaryTv)
            return CardHolder(card, dot, catTag, timeTv, titleTv, summaryTv)
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder !is CardHolder) {
                val tv = holder.itemView as TextView
                tv.text = if (isLoadingMore) "正在加载更多…" else "点击加载更多"
                tv.setOnClickListener { if (!isLoadingMore) onLoadMore() }
                return
            }
            val item = data[position]
            val accent = NotificationDetailBottomSheet.categoryAccentColor(item.category)
            val hairline = ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_hairline)
            val mutedSurface = ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_surface_muted)
            val brandColor = ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_brand)

            holder.card.background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(
                    if (!item.read) {
                        Color.argb(14, Color.red(brandColor), Color.green(brandColor), Color.blue(brandColor))
                    } else {
                        mutedSurface
                    },
                )
                setStroke(
                    dp(1).coerceAtLeast(1),
                    if (!item.read) Color.argb(56, Color.red(brandColor), Color.green(brandColor), Color.blue(brandColor)) else hairline,
                )
            }
            holder.dot.isVisible = !item.read
            holder.catTag.text = NotificationDetailBottomSheet.categoryLabel(item.category)
            holder.catTag.setTextColor(accent)
            holder.catTag.background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat()
                setColor(Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
            holder.timeTv.text = QaTimeFormatter.formatRelative(item.createdAt)
            holder.titleTv.text = item.title
            holder.summaryTv.isVisible = item.summary.isNotBlank()
            holder.summaryTv.text = item.summary
            holder.card.setOnClickListener { onItemClick(item) }
        }
    }

    private class CardHolder(
        val card: LinearLayout,
        val dot: View,
        val catTag: TextView,
        val timeTv: TextView,
        val titleTv: TextView,
        val summaryTv: TextView,
    ) : RecyclerView.ViewHolder(card)

    companion object {
        fun start(activity: Activity) {
            activity.startActivity(Intent(activity, NotificationCenterActivity::class.java))
            AppActivityTransitions.applyForward(activity)
        }
    }
}
