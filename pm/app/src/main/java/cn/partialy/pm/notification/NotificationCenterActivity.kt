package cn.partialy.pm.notification

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionDispatcher
import cn.partialy.pm.action.PmActionUiState
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityNotificationCenterBinding
import cn.partialy.pm.databinding.ItemNotificationFlatRowBinding
import cn.partialy.pm.databinding.ItemNotificationFooterBinding
import cn.partialy.pm.databinding.ItemNotificationGroupHeaderBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.pmdoc.PmDocParser
import cn.partialy.pm.pmdoc.PmDocRenderer
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.im.ImFormatters
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.mine.MineRefreshedChromePolicy
import cn.partialy.pm.ui.navigation.HyperOsSpringSlideTransitionSpec
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredHorizontalAlign
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 原生站内通知中心（严格对齐 `pm/design-html/通知中心/notification-center.html`）：
 * - 列表页（范式二）：顶部 288dp 淡蓝白氛围底 + 固定透明顶栏（全部已读确认弹层）+ 单行左右工具条（左全部/未读胶囊、右刷新+类型下拉）+ 无框直铺时间分组列表 + 顶部羽化滚动；
 * - 详情页（范式一）：全页滑入、单行清透磨砂顶栏（滚过 62dp 渐显标题）、类型语义色胶囊 + 完整时间 + 20sp 标题 + [PmDocRenderer] 原生正文渲染与直达动作。
 */
@AndroidEntryPoint
class NotificationCenterActivity : BaseActivity() {

    @Inject
    lateinit var notificationRepository: NotificationRepository

    @Inject
    lateinit var configManager: ConfigManager

    private lateinit var binding: ActivityNotificationCenterBinding
    private lateinit var adapter: NotificationAdapter

    private var selectedCategory: String = CATEGORY_ALL
    private var unreadOnly: Boolean = false
    private val items = mutableListOf<NotificationListItemDto>()
    private val observedCategories = linkedSetOf<String>()
    private var hasMore = false
    private var loading = false
    private var loadingMore = false

    private var detailOpen = false
    private var activeDetailId: String? = null
    private var activeDetail: NotificationDetailDto? = null
    private val detailActionStates = linkedMapOf<String, PmActionUiState>()
    private val markingReadIds = mutableSetOf<String>()
    private var detailTopTitleShown = false
    private var statusBarTopPx = 0
    private var navBarBottomPx = 0
    private var refreshSpinAnim: ObjectAnimator? = null
    private var detailProgress = 0f
    private var detailAnimator: ValueAnimator? = null
    private var detailScrimView: View? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (detailOpen) {
                closeDetailView()
            }
        }
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (configManager.isLocalMode()) {
            PmMessage.warning(this, R.string.main_local_mode_entered)
            finish()
            return
        }
        if (!AccountSessionStore.read(this).loggedIn) {
            LoginActivity.start(this)
            finish()
            return
        }

        val isDark = isNightMode()
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isDark, lightNavigationBarIcons = !isDark)

        binding = ActivityNotificationCenterBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        onBackPressedDispatcher.addCallback(this, backCallback)

        setupInsets()
        setupListChrome()
        setupDetailChrome()
        applyEmptyIconStyle()
        updateToolbarStyles()
        loadNotifications(reset = true)
    }

    override fun onResume() {
        super.onResume()
        binding.notificationRecyclerView.applyAppearanceFromPrefs()
        binding.detailGlassView.applyAppearanceFromPrefs()
        updateDetailGlassGeometry()
    }

    override fun onDestroy() {
        cancelDetailTransition()
        detachDetailScrim()
        refreshSpinAnim?.cancel()
        refreshSpinAnim = null
        binding.detailGlassView.bindBackdropSource(null)
        super.onDestroy()
    }

    private fun setupInsets() {
        binding.notificationRoot.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            navBarBottomPx = insets.bottom

            binding.listStatusBarSpacer.updateLayoutParams<ViewGroup.LayoutParams> {
                height = statusBarTopPx
            }
            binding.detailStatusBarSpacer.updateLayoutParams<ViewGroup.LayoutParams> {
                height = statusBarTopPx
            }
            binding.notificationRecyclerView.updatePadding(
                bottom = dp(28) + navBarBottomPx,
            )
            val detailTopPadding = statusBarTopPx + dp(48) + dp(8)
            binding.detailScrollView.updatePadding(
                top = detailTopPadding,
                bottom = navBarBottomPx,
            )
            updateDetailGlassGeometry()
        }
    }

    private fun setupListChrome() {
        binding.listBackBtn.setOnClickListener { finish() }
        binding.readAllBtn.setOnClickListener { confirmMarkAllRead() }

        binding.segAllBtn.setOnClickListener {
            if (unreadOnly) {
                unreadOnly = false
                updateToolbarStyles()
                loadNotifications(reset = true)
            }
        }
        binding.segUnreadBtn.setOnClickListener {
            if (!unreadOnly) {
                unreadOnly = true
                updateToolbarStyles()
                loadNotifications(reset = true)
            }
        }

        binding.listRefreshBtn.setOnClickListener {
            startRefreshSpin()
            loadNotifications(reset = true, fromManualRefresh = true)
        }

        binding.typeSelectTrigger.setOnClickListener { showCategoryDropdown() }

        adapter = NotificationAdapter(
            onItemClick = ::openNotificationDetail,
            onLoadMore = { loadNotifications(reset = false) },
        )
        binding.notificationRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@NotificationCenterActivity)
            this.adapter = this@NotificationCenterActivity.adapter
            itemAnimator = null
        }
    }

    private fun setupDetailChrome() {
        binding.detailBackBtn.setOnClickListener { closeDetailView() }
        binding.detailInvalidBackBtn.setOnClickListener {
            closeDetailView()
            loadNotifications(reset = true)
        }
        binding.detailGlassView.applyAppearanceFromPrefs()
        binding.detailGlassView.bindBackdropSource(binding.detailBackdrop)
        binding.detailGlassView.glassProgress = 0f

        binding.detailScrollView.setOnScrollChangeListener(
            NestedScrollView.OnScrollChangeListener { _, _, scrollY, _, _ ->
                syncDetailScrollChrome(scrollY)
            },
        )
    }

    private fun updateDetailGlassGeometry() {
        val solidHeight = statusBarTopPx + dp(48)
        if (solidHeight <= 0) return
        binding.detailGlassView.activeSolidHeightPx = solidHeight.toFloat()
        val totalHeight = solidHeight + ceil(binding.detailGlassView.effectiveFeatherHeightPx).toInt()
        if (binding.detailGlassView.layoutParams.height != totalHeight) {
            binding.detailGlassView.updateLayoutParams<ViewGroup.LayoutParams> {
                height = totalHeight
            }
        }
    }

    private fun syncDetailScrollChrome(scrollY: Int) {
        val density = resources.displayMetrics.density
        val progress = MineRefreshedChromePolicy.ambientGlassProgress(scrollY.toFloat(), density)
        binding.detailGlassView.glassProgress = progress
        if (progress > 0.001f) {
            binding.detailGlassView.notifyBackdropChanged()
        }
        val shouldShowTitle = scrollY > dp(62)
        if (shouldShowTitle != detailTopTitleShown) {
            detailTopTitleShown = shouldShowTitle
            binding.detailTopbarTitle.animate().cancel()
            binding.detailTopbarTitle.animate()
                .alpha(if (shouldShowTitle) 1f else 0f)
                .translationY(if (shouldShowTitle) 0f else dp(4).toFloat())
                .setDuration(180L)
                .start()
        }
    }

    private fun applyEmptyIconStyle() {
        val isDark = isNightMode()
        val skyPalette = NotificationVisualSpec.palette(NotificationVisualSpec.Tone.SKY, isDark)
        val iconBg = NotificationVisualSpec.createSoftIconBackground(
            tone = NotificationVisualSpec.Tone.SKY,
            isDark = isDark,
            cornerRadiusPx = dp(18).toFloat(),
            strokeWidthPx = dp(1).coerceAtLeast(1),
        )
        binding.listStateIconBox.background = iconBg
        ImageViewCompat.setImageTintList(binding.listStateIcon, ColorStateList.valueOf(skyPalette.fg))

        binding.detailInvalidIconBox.background = NotificationVisualSpec.createSoftIconBackground(
            tone = NotificationVisualSpec.Tone.SKY,
            isDark = isDark,
            cornerRadiusPx = dp(18).toFloat(),
            strokeWidthPx = dp(1).coerceAtLeast(1),
        )
        ImageViewCompat.setImageTintList(binding.detailInvalidIcon, ColorStateList.valueOf(skyPalette.fg))
    }

    private fun updateToolbarStyles() {
        val isDark = isNightMode()
        val primaryText = ContextCompat.getColor(this, R.color.mine_refreshed_text_primary)
        val secondaryText = ContextCompat.getColor(this, R.color.mine_refreshed_text_secondary)
        val brandColor = ContextCompat.getColor(this, R.color.mine_refreshed_brand)
        val brandSoft = ContextCompat.getColor(this, R.color.mine_refreshed_brand_soft)
        val hairline = ContextCompat.getColor(this, R.color.mine_refreshed_hairline)
        val mutedSurface = ContextCompat.getColor(this, R.color.mine_refreshed_surface_muted)
        val activeSegFill = if (isDark) Color.parseColor("#252A36") else Color.WHITE
        val pillBg = if (isDark) Color.argb(15, 255, 255, 255) else Color.argb(184, 255, 255, 255)
        val brandStroke = if (isDark) Color.argb(71, 56, 189, 248) else Color.argb(56, 0, 119, 255)

        // 分段轨道
        binding.readFilterTrack.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(mutedSurface)
            setStroke(dp(1).coerceAtLeast(1), hairline)
        }

        // 「全部」段
        binding.segAllBtn.setTextColor(if (!unreadOnly) primaryText else secondaryText)
        binding.segAllBtn.setTypeface(null, if (!unreadOnly) Typeface.BOLD else Typeface.NORMAL)
        binding.segAllBtn.background = if (!unreadOnly) {
            GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(activeSegFill)
            }
        } else {
            null
        }

        // 「未读」段
        binding.segUnreadLabel.setTextColor(if (unreadOnly) primaryText else secondaryText)
        binding.segUnreadLabel.setTypeface(null, if (unreadOnly) Typeface.BOLD else Typeface.NORMAL)
        binding.segUnreadBtn.background = if (unreadOnly) {
            GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(activeSegFill)
            }
        } else {
            null
        }

        // 圆形刷新按钮
        binding.listRefreshBtn.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(pillBg)
            setStroke(dp(1).coerceAtLeast(1), hairline)
        }

        // 类型下拉触发器
        val hasCategoryFilter = selectedCategory != CATEGORY_ALL
        val activeMeta = if (hasCategoryFilter) NotificationVisualSpec.resolveCategory(selectedCategory) else null
        binding.typeSelectLabel.text = activeMeta?.label ?: "全部类型"
        binding.typeSelectLabel.setTextColor(if (hasCategoryFilter) brandColor else primaryText)
        ImageViewCompat.setImageTintList(
            binding.typeSelectChevron,
            ColorStateList.valueOf(if (hasCategoryFilter) brandColor else primaryText),
        )
        binding.typeSelectDot.isVisible = activeMeta != null
        if (activeMeta != null) {
            binding.typeSelectDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(activeMeta.tone.dotColor)
            }
        }
        binding.typeSelectTrigger.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(if (hasCategoryFilter) brandSoft else pillBg)
            setStroke(dp(1).coerceAtLeast(1), if (hasCategoryFilter) brandStroke else hairline)
        }
    }

    private fun showCategoryDropdown() {
        val allMetas = buildList {
            addAll(NotificationVisualSpec.defaultCategories)
            val known = map { it.key }.toSet()
            observedCategories.forEach { cat ->
                if (cat !in known && cat != CATEGORY_ALL) {
                    add(NotificationVisualSpec.resolveCategory(cat))
                }
            }
        }
        val options = buildList {
            add(PmAnchoredSelectOption(value = CATEGORY_ALL, label = "全部类型"))
            allMetas.forEach { meta ->
                add(PmAnchoredSelectOption(value = meta.key, label = meta.label))
            }
        }
        PmAnchoredSelect.show(
            anchor = binding.typeSelectTrigger,
            options = options,
            selectedValue = selectedCategory,
            arrowView = binding.typeSelectChevron,
            minWidthDp = 136,
            maxWidthDp = 184,
            horizontalAlign = PmAnchoredHorizontalAlign.END,
            topOffsetDp = 40,
            onSelected = { next ->
                if (selectedCategory != next) {
                    selectedCategory = next
                    updateToolbarStyles()
                    loadNotifications(reset = true)
                }
            },
        )
    }

    private fun startRefreshSpin() {
        refreshSpinAnim?.cancel()
        refreshSpinAnim = ObjectAnimator.ofFloat(binding.listRefreshIcon, View.ROTATION, 0f, 360f).apply {
            duration = 650L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopRefreshSpin() {
        refreshSpinAnim?.cancel()
        refreshSpinAnim = null
        binding.listRefreshIcon.rotation = 0f
    }

    private fun loadNotifications(reset: Boolean, fromManualRefresh: Boolean = false) {
        if (reset) {
            if (loading) return
            loading = true
            if (items.isEmpty()) showListLoading()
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
                    limit = PAGE_LIMIT,
                    category = selectedCategory,
                    unreadOnly = unreadOnly,
                )
                if (reset) items.clear()
                items.addAll(page.list)
                page.list.forEach { item ->
                    if (item.category.isNotBlank()) observedCategories += item.category
                }
                hasMore = page.hasMore
                syncListUi()
                if (fromManualRefresh) {
                    PmMessage.info(this@NotificationCenterActivity, "已刷新")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (items.isEmpty()) {
                    showListState(
                        title = e.message ?: "加载通知失败",
                        subtitle = "请检查网络连接后重试",
                        actionText = "重新加载",
                        onAction = { loadNotifications(reset = true) },
                    )
                } else {
                    PmMessage.error(this@NotificationCenterActivity, e.message ?: "加载失败")
                }
            } finally {
                loading = false
                loadingMore = false
                stopRefreshSpin()
                adapter.setLoadingMore(false)
            }
        }
    }

    private fun syncListUi() {
        val unreadCount = NotificationUnreadStore.count
        val badgeText = ImFormatters.formatBadgeCount(unreadCount)
        binding.listUnreadBadge.text = badgeText
        binding.listUnreadBadge.isVisible = badgeText.isNotEmpty()

        val canReadAll = unreadCount > 0
        binding.readAllBtn.isEnabled = canReadAll
        binding.readAllBtn.alpha = if (canReadAll) 1f else 0.36f

        if (items.isEmpty()) {
            val hasFilter = unreadOnly || selectedCategory != CATEGORY_ALL
            showListState(
                title = if (unreadOnly) "暂无未读通知" else "暂无通知",
                subtitle = if (hasFilter) "可以切换筛选条件查看全部历史通知" else null,
                actionText = if (hasFilter) "查看全部" else null,
                onAction = if (hasFilter) {
                    {
                        unreadOnly = false
                        selectedCategory = CATEGORY_ALL
                        updateToolbarStyles()
                        loadNotifications(reset = true)
                    }
                } else {
                    null
                },
            )
            adapter.submit(emptyList())
        } else {
            binding.listLoadingContainer.isVisible = false
            binding.listStateContainer.isVisible = false
            binding.notificationRecyclerView.isVisible = true
            adapter.submit(NotificationVisualSpec.buildGroupedRows(items, hasMore))
        }
    }

    private fun showListLoading() {
        binding.listLoadingContainer.isVisible = true
        binding.listLoadingView.start()
        binding.notificationRecyclerView.isVisible = false
        binding.listStateContainer.isVisible = false
    }

    private fun showListState(
        title: String,
        subtitle: String? = null,
        actionText: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        binding.listLoadingContainer.isVisible = false
        binding.notificationRecyclerView.isVisible = false
        binding.listStateContainer.isVisible = true
        binding.listStateTitle.text = title
        binding.listStateSub.isVisible = !subtitle.isNullOrBlank()
        binding.listStateSub.text = subtitle.orEmpty()
        binding.listStateActionBtn.isVisible = !actionText.isNullOrBlank() && onAction != null
        binding.listStateActionBtn.text = actionText.orEmpty()
        binding.listStateActionBtn.setOnClickListener { onAction?.invoke() }
    }

    private fun confirmMarkAllRead() {
        if (NotificationUnreadStore.count <= 0) return
        val scopeLabel = if (selectedCategory == CATEGORY_ALL) {
            "全部未读通知"
        } else {
            "「${NotificationVisualSpec.resolveCategory(selectedCategory).label}」下的全部未读通知"
        }
        PmBottomSheet.showConfirmSheet(
            activity = this,
            title = "确认全部标为已读？",
            message = "当前列表中的${scopeLabel}将被标记为已读。",
            confirmText = "全部已读",
            onConfirm = { performMarkAllRead() },
        )
    }

    private fun performMarkAllRead() {
        lifecycleScope.launch {
            try {
                val res = notificationRepository.markAllRead(selectedCategory)
                val now = System.currentTimeMillis()
                for (i in items.indices) {
                    val cur = items[i]
                    if (!cur.read && (selectedCategory == CATEGORY_ALL || cur.category == selectedCategory)) {
                        items[i] = cur.copy(read = true, readAt = now)
                    }
                }
                if (unreadOnly) items.clear()
                syncListUi()
                PmMessage.success(
                    this@NotificationCenterActivity,
                    if (res.markedCount > 0) "已标为已读 (${res.markedCount})" else "暂无未读通知",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PmMessage.error(this@NotificationCenterActivity, e.message ?: "标记已读失败")
            }
        }
    }

    private fun openNotificationDetail(item: NotificationListItemDto) {
        val currentItem = items.firstOrNull { it.id == item.id } ?: item
        val shouldMarkRead = !currentItem.read && markingReadIds.add(item.id)
        activeDetailId = item.id
        showDetailView()
        showDetailLoading()

        lifecycleScope.launch {
            try {
                val detail = notificationRepository.getDetail(item.id, markRead = shouldMarkRead)
                if (shouldMarkRead) {
                    val idx = items.indexOfFirst { it.id == item.id }
                    val stillUnread = if (idx >= 0) !items[idx].read else true
                    if (idx >= 0 && stillUnread) {
                        items[idx] = items[idx].copy(
                            read = true,
                            readAt = detail.readAt ?: System.currentTimeMillis(),
                        )
                    }
                    if (stillUnread) {
                        NotificationUnreadStore.decrement()
                    }
                    if (unreadOnly) {
                        items.removeAll { it.id == item.id }
                    }
                    syncListUi()
                }
                if (activeDetailId != item.id) return@launch
                if (!isFinishing && !isDestroyed && detailOpen && activeDetailId == item.id) {
                    renderDetailContent(detail)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotificationApiException) {
                if (activeDetailId != item.id) return@launch
                if (e.isNotFound) {
                    showDetailInvalid()
                } else {
                    PmMessage.error(this@NotificationCenterActivity, e.message)
                    closeDetailView()
                }
            } catch (e: Exception) {
                if (activeDetailId != item.id) return@launch
                PmMessage.error(this@NotificationCenterActivity, e.message ?: "读取通知详情失败")
                closeDetailView()
            } finally {
                if (shouldMarkRead) {
                    markingReadIds.remove(item.id)
                }
            }
        }
    }

    private fun showDetailView() {
        detailOpen = true
        backCallback.isEnabled = true
        detailTopTitleShown = false

        binding.detailScrollView.scrollTo(0, 0)
        binding.detailGlassView.glassProgress = 0f
        binding.detailTopbarTitle.animate().cancel()
        binding.detailTopbarTitle.alpha = 0f
        binding.detailTopbarTitle.translationY = dp(4).toFloat()

        transitionDetailView()
    }

    private fun closeDetailView() {
        if (!detailOpen) return
        detailOpen = false
        activeDetailId = null
        activeDetail = null
        detailActionStates.clear()
        backCallback.isEnabled = false
        transitionDetailView()
    }

    private fun transitionDetailView() {
        cancelDetailTransition()
        val target = if (detailOpen) 1f else 0f
        val startEased = detailProgress
        val pageWidth = binding.notificationRoot.width
        if (startEased == target || !ValueAnimator.areAnimatorsEnabled() || pageWidth <= 0) {
            settleDetailView()
            return
        }
        val durationMs = if (detailOpen) {
            HyperOsSpringSlideTransitionSpec.enterDurationMs
        } else {
            HyperOsSpringSlideTransitionSpec.exitDurationMs
        }
        binding.viewList.isInvisible = false
        binding.viewDetail.isVisible = true
        attachDetailScrim(HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(startEased))
        renderDetailFrame(startEased, pageWidth)
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val raw = anim.animatedValue as Float
                val spring = HyperOsSpringSlideTransitionSpec.evaluateSpringProgress(raw)
                val eased = (startEased + (target - startEased) * spring).coerceIn(0f, 1f)
                renderDetailFrame(eased, pageWidth)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (detailAnimator === animation) {
                        detailAnimator = null
                        if (detailProgress == target) settleDetailView()
                    }
                }
            })
        }
        detailAnimator = animator
        animator.start()
    }

    private fun cancelDetailTransition() {
        val animator = detailAnimator
        detailAnimator = null
        animator?.cancel()
    }

    private fun renderDetailFrame(eased: Float, pageWidth: Int) {
        detailProgress = eased.coerceIn(0f, 1f)
        HyperOsSpringSlideTransitionSpec.applyEasedFrame(
            frontView = binding.viewDetail,
            backView = binding.viewList,
            easedProgress = detailProgress,
            containerWidthPx = pageWidth,
            clipRoundedCorners = !isInActivityDrawer,
        )
        detailScrimView?.alpha = HyperOsSpringSlideTransitionSpec.resolveScrimAlphaForEased(detailProgress)
    }

    private fun settleDetailView() {
        detailProgress = if (detailOpen) 1f else 0f
        detachDetailScrim()
        HyperOsSpringSlideTransitionSpec.resetView(binding.viewDetail)
        HyperOsSpringSlideTransitionSpec.resetView(binding.viewList)
        binding.viewList.isInvisible = detailOpen
        binding.viewDetail.isVisible = detailOpen
        binding.viewList.importantForAccessibility = if (detailOpen) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    private fun attachDetailScrim(initialAlpha: Float) {
        val root = binding.notificationRoot
        val scrim = detailScrimView ?: View(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }.also { detailScrimView = it }
        (scrim.parent as? ViewGroup)?.removeView(scrim)
        val detailIndex = root.indexOfChild(binding.viewDetail)
        if (detailIndex >= 0) {
            root.addView(
                scrim,
                detailIndex,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
            scrim.alpha = initialAlpha.coerceIn(0f, 1f)
            scrim.visibility = View.VISIBLE
        }
    }

    private fun detachDetailScrim() {
        detailScrimView?.let { scrim ->
            (scrim.parent as? ViewGroup)?.removeView(scrim)
        }
        detailScrimView = null
    }

    private fun showDetailLoading() {
        binding.detailLoadingContainer.isVisible = true
        binding.detailLoadingView.start()
        binding.detailScrollView.isVisible = false
        binding.detailInvalidContainer.isVisible = false
    }

    private fun showDetailInvalid() {
        binding.detailLoadingContainer.isVisible = false
        binding.detailScrollView.isVisible = false
        binding.detailInvalidContainer.isVisible = true
        binding.detailTopbarTitle.text = "通知已失效"
        binding.detailTopbarTitle.alpha = 1f
        binding.detailTopbarTitle.translationY = 0f
    }

    private fun renderDetailContent(detail: NotificationDetailDto, preserveLocalActionStates: Boolean = false) {
        activeDetail = detail
        if (!preserveLocalActionStates) {
            detailActionStates.clear()
            detail.actionStates?.forEach { (uri, dto) ->
                detailActionStates[uri] = dto.toUiState()
            }
        }
        binding.detailLoadingContainer.isVisible = false
        binding.detailInvalidContainer.isVisible = false
        binding.detailScrollView.isVisible = true

        val isDark = isNightMode()
        val meta = NotificationVisualSpec.resolveCategory(detail.category)
        val tone = NotificationVisualSpec.resolveItemTone(detail.category, detail.tone)
        val palette = NotificationVisualSpec.palette(tone, isDark)
        val iconRes = NotificationVisualSpec.resolveItemIcon(detail.category, detail.tone)

        val title = detail.title.ifBlank { "站内通知" }
        binding.detailTopbarTitle.text = title
        binding.detailTitle.text = title
        binding.detailMetaTime.text = NotificationVisualSpec.formatFullTime(detail.createdAt)

        binding.detailTypePill.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(palette.chipBg)
        }
        binding.detailTypeIcon.setImageResource(iconRes)
        ImageViewCompat.setImageTintList(binding.detailTypeIcon, ColorStateList.valueOf(palette.fg))
        binding.detailTypeLabel.text = meta.label
        binding.detailTypeLabel.setTextColor(palette.fg)

        val doc = detail.body?.takeIf { it.blocks.isNotEmpty() }
            ?: PmDocParser.plainTextDoc(detail.summary.ifBlank { title })

        PmDocRenderer.render(
            container = binding.detailBodyContainer,
            doc = doc,
            actionStates = detailActionStates.toMap(),
            actionStatus = detail.actionStatus,
            actionLabel = detail.actionLabel,
            onAction = { actionBinding ->
                val uri = actionBinding.select("android")
                if (uri.isNullOrBlank()) {
                    PmMessage.error(this, R.string.common_operation_failed)
                    return@render
                }
                val result = PmActionDispatcher.execute(
                    uri,
                    PmActionDispatcher.Context(
                        activity = this,
                        notificationId = detail.id,
                        onActionStateChanged = { nextState ->
                            if (activeDetailId != detail.id || isFinishing || isDestroyed) return@Context
                            detailActionStates[uri] = nextState
                            val latestDetail = activeDetail ?: detail
                            renderDetailContent(latestDetail, preserveLocalActionStates = true)
                        },
                    ),
                )
                if (!result.success && result.code != "BUSY" && result.code != "LOGIN_REQUIRED") {
                    PmMessage.error(this, result.message ?: getString(R.string.common_operation_failed))
                }
            },
        )
    }

    private inner class NotificationAdapter(
        private val onItemClick: (NotificationListItemDto) -> Unit,
        private val onLoadMore: () -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var rows: List<NotificationVisualSpec.ListRow> = emptyList()
        private var isLoadingMore = false

        fun submit(next: List<NotificationVisualSpec.ListRow>) {
            rows = next
            notifyDataSetChanged()
        }

        fun setLoadingMore(loading: Boolean) {
            isLoadingMore = loading
            val footerIdx = rows.indexOfLast { it is NotificationVisualSpec.ListRow.Footer }
            if (footerIdx >= 0) notifyItemChanged(footerIdx)
        }

        override fun getItemCount(): Int = rows.size

        override fun getItemViewType(position: Int): Int = when (rows[position]) {
            is NotificationVisualSpec.ListRow.GroupHeader -> VIEW_TYPE_HEADER
            is NotificationVisualSpec.ListRow.NotificationItem -> VIEW_TYPE_ITEM
            is NotificationVisualSpec.ListRow.Footer -> VIEW_TYPE_FOOTER
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return when (viewType) {
                VIEW_TYPE_HEADER -> GroupHeaderHolder(
                    ItemNotificationGroupHeaderBinding.inflate(inflater, parent, false),
                )
                VIEW_TYPE_FOOTER -> FooterHolder(
                    ItemNotificationFooterBinding.inflate(inflater, parent, false),
                )
                else -> RowHolder(
                    ItemNotificationFlatRowBinding.inflate(inflater, parent, false),
                )
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is NotificationVisualSpec.ListRow.GroupHeader ->
                    (holder as GroupHeaderHolder).bind(row.label)
                is NotificationVisualSpec.ListRow.NotificationItem ->
                    (holder as RowHolder).bind(row)
                is NotificationVisualSpec.ListRow.Footer ->
                    (holder as FooterHolder).bind(row.hasMore, isLoadingMore)
            }
        }

        private inner class GroupHeaderHolder(
            private val hb: ItemNotificationGroupHeaderBinding,
        ) : RecyclerView.ViewHolder(hb.root) {
            fun bind(label: String) {
                hb.groupLabel.text = label
            }
        }

        private inner class RowHolder(
            private val rb: ItemNotificationFlatRowBinding,
        ) : RecyclerView.ViewHolder(rb.root) {
            fun bind(row: NotificationVisualSpec.ListRow.NotificationItem) {
                val item = row.item
                val isDark = isNightMode()
                val tone = NotificationVisualSpec.resolveItemTone(item.category, item.tone)
                val palette = NotificationVisualSpec.palette(tone, isDark)
                val iconRes = NotificationVisualSpec.resolveItemIcon(item.category, item.tone)

                val primaryText = ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_text_primary)
                val secondaryText = ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_text_secondary)
                val tertiaryText = ContextCompat.getColor(this@NotificationCenterActivity, R.color.mine_refreshed_text_tertiary)

                rb.rowIconContainer.background = NotificationVisualSpec.createSoftIconBackground(
                    tone = tone,
                    isDark = isDark,
                    cornerRadiusPx = dp(12).toFloat(),
                    strokeWidthPx = dp(1).coerceAtLeast(1),
                )
                rb.rowIconContainer.alpha = if (item.read) 0.68f else 1f
                rb.rowIconView.setImageResource(iconRes)
                ImageViewCompat.setImageTintList(rb.rowIconView, ColorStateList.valueOf(palette.fg))

                rb.rowTitle.text = item.title
                rb.rowTitle.setTextColor(if (item.read) secondaryText else primaryText)
                rb.rowTitle.setTypeface(null, if (item.read) Typeface.NORMAL else Typeface.BOLD)

                rb.rowTime.text = NotificationVisualSpec.formatRelativeTime(item.createdAt)
                rb.rowUnreadDot.isVisible = !item.read

                rb.rowSummary.isVisible = item.summary.isNotBlank()
                rb.rowSummary.text = item.summary
                rb.rowSummary.setTextColor(if (item.read) tertiaryText else secondaryText)

                rb.rowDivider.isVisible = row.showBottomDivider
                rb.rowRoot.setOnClickListener { onItemClick(item) }
            }
        }

        private inner class FooterHolder(
            private val fb: ItemNotificationFooterBinding,
        ) : RecyclerView.ViewHolder(fb.root) {
            fun bind(hasMore: Boolean, loadingMore: Boolean) {
                fb.footerLoadMoreBtn.isVisible = hasMore
                fb.footerNoMoreText.isVisible = !hasMore
                fb.footerLoadMoreBtn.text = if (loadingMore) "正在加载…" else "加载更多"
                fb.footerLoadMoreBtn.isEnabled = !loadingMore
                fb.footerLoadMoreBtn.setOnClickListener {
                    if (!loadingMore) onLoadMore()
                }
            }
        }
    }

    companion object {
        private const val CATEGORY_ALL = "all"
        private const val PAGE_LIMIT = 20
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ITEM = 1
        private const val VIEW_TYPE_FOOTER = 2

        fun start(activity: Activity) {
            val intent = Intent(activity, NotificationCenterActivity::class.java)
            AppActivityTransitions.startDrawerPage(activity, intent, useMiniPlayerTransition = false)
        }
    }
}
