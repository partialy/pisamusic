package cn.partialy.pm.ui.discover.qa

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionDispatcher
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.databinding.FragmentDiscoverFaqBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.qa.QaPublicListItemDto
import cn.partialy.pm.network.qa.QaTimeFormatter
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.discover.nativeui.DiscoverNativeFragment
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.ui.discover.nativeui.DiscoverTabHost
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 发现页 Tab 2：原生 FAQ 问答区
 * - 手机端：RecyclerView 顶部内嵌搜索与双操作胶囊，点击问答弹出 QaDetailBottomSheet
 * - 平板横屏（w720dp-h500dp-land）：3A Master-Detail 左右分栏（40% 列表 : 60% 常驻详情与评论输入栏），
 *   顶部单行工具栏，点击左栏直接切换右栏内容并联动高亮，免频繁弹窗。
 */
@AndroidEntryPoint
class DiscoverFaqSubFragment : Fragment() {

    private var _binding: FragmentDiscoverFaqBinding? = null
    private val binding get() = _binding!!
    private val isTabletSplit: Boolean
        get() = _binding?.faqDetailPaneContainer != null

    private val viewModel: DiscoverFaqViewModel by viewModels(
        ownerProducer = { requireParentFragment() },
    )

    private var adapter: FaqListAdapter? = null
    private var detailSheet: QaDetailBottomSheet? = null
    private var embeddedDetailController: QaDetailPanelController? = null
    private var askSheet: QaAskBottomSheet? = null
    private var mineSheet: QaMyQuestionsBottomSheet? = null

    private var topInsetPx: Int = 0
    private var bottomInsetPx: Int = 0
    private var imeBottomInsetPx: Int = 0
    private var horizontalSafeInsets: Pair<Int, Int> = 0 to 0
    private var listScrollOffsetPx: Int = 0
    private var detailScrollOffsetPx: Int = 0
    private var syncingTabletSearchText: Boolean = false
    private var searchDebounceJob: Job? = null
    private var lastKnownLoggedIn: Boolean? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDiscoverFaqBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupTabletChromeIfNeeded()
        setupRecycler()
        observeHostInsets()
        observeState()
        viewModel.ensureInitialized()
    }

    override fun onResume() {
        super.onResume()
        viewModel.ensureInitialized()
    }

    override fun onPause() {
        embeddedDetailController?.hideIme()
        super.onPause()
    }

    override fun onDestroyView() {
        searchDebounceJob?.cancel()
        searchDebounceJob = null
        detailSheet?.dismiss()
        detailSheet = null
        embeddedDetailController?.hideIme()
        embeddedDetailController = null
        askSheet?.dismiss()
        askSheet = null
        mineSheet?.dismiss()
        mineSheet = null
        _binding?.faqRecycler?.adapter = null
        adapter = null
        _binding?.let { ViewCompat.setOnApplyWindowInsetsListener(it.root, null) }
        _binding = null
        super.onDestroyView()
    }

    private fun setupTabletChromeIfNeeded() {
        val b = _binding ?: return
        val detailContainer = b.faqDetailPaneContainer ?: return
        val act = activity ?: return
        val ctx = requireContext()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).roundToInt()

        val surfaceColor = ContextCompat.getColor(ctx, R.color.pm_sheet_surface)
        val hairlineColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
        val mutedColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted)
        val skyTone = DiscoverSemanticPalette.tone(ctx, "sky")

        b.faqTabletSearchBox?.background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat()
            setColor(surfaceColor)
            setStroke(dp(1).coerceAtLeast(1), hairlineColor)
        }
        b.faqTabletSearchClear?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(mutedColor)
        }
        b.faqTabletAskBtn?.background = GradientDrawable().apply {
            cornerRadius = dp(13).toFloat()
            setColor(skyTone.cardStart)
            setStroke(dp(1).coerceAtLeast(1), skyTone.stroke)
        }
        b.faqTabletMineBtn?.background = GradientDrawable().apply {
            cornerRadius = dp(13).toFloat()
            setColor(surfaceColor)
            setStroke(dp(1).coerceAtLeast(1), hairlineColor)
        }
        b.faqTabletMineDot?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#10B981"))
        }

        b.faqTabletSearchInput?.doAfterTextChanged { editable ->
            if (syncingTabletSearchText) return@doAfterTextChanged
            val text = editable?.toString().orEmpty()
            b.faqTabletSearchClear?.isVisible = text.isNotEmpty()
            onKeywordChanged(text)
        }
        b.faqTabletSearchInput?.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                onKeywordSearchSubmit()
                true
            } else {
                false
            }
        }
        b.faqTabletSearchClear?.setOnClickListener {
            b.faqTabletSearchInput?.text?.clear()
            onKeywordSearchSubmit()
        }
        b.faqTabletAskBtn?.setOnClickListener { handleOpenAsk() }
        b.faqTabletMineBtn?.setOnClickListener { handleOpenMine() }

        val panel = QaDetailPanelController(
            activity = act,
            viewModel = viewModel,
            embedded = true,
            onInlineAction = ::handleEmbeddedInlineAction,
            onScrollChanged = { scrollY ->
                detailScrollOffsetPx = scrollY
                reportScrollToHost()
            },
        )
        embeddedDetailController = panel
        detailContainer.removeAllViews()
        detailContainer.addView(panel.rootView)

        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            if (imeBottomInsetPx != imeBottom) {
                imeBottomInsetPx = imeBottom
                applyRecyclerPadding()
            }
            insets
        }
    }

    private fun onKeywordChanged(keyword: String) {
        viewModel.setKeyword(keyword)
        searchDebounceJob?.cancel()
        searchDebounceJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(260L)
            viewModel.loadPublicList(reset = true)
        }
    }

    private fun onKeywordSearchSubmit() {
        searchDebounceJob?.cancel()
        viewModel.loadPublicList(reset = true)
    }

    private fun setupRecycler() {
        val faqAdapter = FaqListAdapter(
            showHeader = !isTabletSplit,
            tabletSplitMode = isTabletSplit,
            onKeywordChanged = ::onKeywordChanged,
            onKeywordSearchSubmit = ::onKeywordSearchSubmit,
            onAskClick = { handleOpenAsk() },
            onMineClick = { handleOpenMine() },
            onItemClick = { item -> openDetail(item.id) },
            onLoadMoreClick = { viewModel.loadPublicList(reset = false) },
            onRetryClick = { viewModel.loadPublicList(reset = true) },
        )
        adapter = faqAdapter
        binding.faqRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.faqRecycler.adapter = faqAdapter
        binding.faqRecycler.itemAnimator = null
        binding.faqRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                listScrollOffsetPx = recyclerView.computeVerticalScrollOffset().coerceAtLeast(0)
                reportScrollToHost()
            }
        })
        binding.faqSwipeRefresh.setOnRefreshListener {
            viewModel.loadPublicList(reset = true)
            if (AccountSessionStore.read(requireContext()).loggedIn) {
                viewModel.loadMyQuestions(reset = true, silent = true)
            }
        }
    }

    private fun reportScrollToHost() {
        val offset = if (isTabletSplit) {
            maxOf(listScrollOffsetPx, detailScrollOffsetPx)
        } else {
            listScrollOffsetPx
        }
        (parentFragment as? DiscoverTabHost)?.onTabScrolled(DiscoverNativeFragment.TAB_FAQ, offset)
    }

    private fun observeHostInsets() {
        val host = parentFragment as? DiscoverTabHost ?: return
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyRecyclerPadding()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { top ->
                        topInsetPx = top
                        applyRecyclerPadding()
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { bottom ->
                        bottomInsetPx = bottom
                        applyRecyclerPadding()
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { safeInsets ->
                        horizontalSafeInsets = safeInsets
                        applyRecyclerPadding()
                    }
                }
            }
        }
    }

    private fun applyRecyclerPadding() {
        val b = _binding ?: return
        val ctx = context ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        if (isTabletSplit) {
            val sidePad = (PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP * density).roundToInt()
            val topPad = topInsetPx + (8 * density).roundToInt()
            val chromeBottom = bottomInsetPx + (12 * density).roundToInt()
            val imeBottom = if (imeBottomInsetPx > 0) imeBottomInsetPx + (8 * density).roundToInt() else 0
            b.faqRoot.setPadding(
                horizontalSafeInsets.first + sidePad,
                topPad,
                horizontalSafeInsets.second + sidePad,
                maxOf(chromeBottom, imeBottom),
            )
            b.faqRecycler.setPadding(0, 0, 0, (12 * density).roundToInt())
            b.faqSwipeRefresh.setProgressViewOffset(false, 0, (48 * density).roundToInt())
            return
        }

        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val useTabletWidePad = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootW,
            windowHeightPx = rootH,
            isLandscape = PmAdaptiveMetrics.isLandscape(ctx),
            density = density,
        )
        // FAQ 条目自身已含 16dp 左右 padding，平板横屏额外补齐 20dp 至首页 36dp 基线。
        val extraSidePad = if (useTabletWidePad) {
            ((PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP - 16) * density).roundToInt()
        } else {
            0
        }
        val topPad = topInsetPx + (8 * density).toInt()
        val bottomPad = bottomInsetPx + (16 * density).toInt()
        b.faqRecycler.setPadding(
            horizontalSafeInsets.first + extraSidePad,
            topPad,
            horizontalSafeInsets.second + extraSidePad,
            bottomPad,
        )
        b.faqSwipeRefresh.setProgressViewOffset(false, topPad, topPad + (48 * density).toInt())
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    binding.faqSwipeRefresh.isRefreshing = state.listLoading && state.items.isNotEmpty()
                    bindTabletToolbar(state)
                    adapter?.updateState(state)
                    detailSheet?.render(state)
                    embeddedDetailController?.render(state)
                    askSheet?.render(state)
                    mineSheet?.render(state)

                    if (lastKnownLoggedIn != null && lastKnownLoggedIn != state.loggedIn && !state.loggedIn) {
                        askSheet?.dismiss()
                        mineSheet?.dismiss()
                    }
                    lastKnownLoggedIn = state.loggedIn

                    val pendingId = viewModel.consumePendingOpenFaqId()
                    if (!pendingId.isNullOrBlank()) {
                        openDetail(pendingId)
                    } else if (isTabletSplit && state.activeQaId == null && state.items.isNotEmpty()) {
                        viewModel.openDetail(state.items.first().id)
                    }

                    when (viewModel.consumePendingFaqSheet()) {
                        cn.partialy.pm.activity.MainFaqSheetTarget.MY_QUESTIONS -> handleOpenMine()
                        cn.partialy.pm.activity.MainFaqSheetTarget.ASK_QUESTION -> handleOpenAsk()
                        null -> Unit
                    }
                }
            }
        }
    }

    private fun bindTabletToolbar(state: DiscoverFaqUiState) {
        val b = _binding ?: return
        b.faqTabletMineDot?.isVisible = state.hasRepliedMine
        val input = b.faqTabletSearchInput ?: return
        if (input.text?.toString().orEmpty() != state.keyword) {
            syncingTabletSearchText = true
            input.setText(state.keyword)
            input.setSelection(state.keyword.length)
            syncingTabletSearchText = false
        }
        b.faqTabletSearchClear?.isVisible = state.keyword.isNotEmpty()
    }

    private fun handleEmbeddedInlineAction(binding: PmActionBinding) {
        val act = activity ?: return
        val uri = binding.select("android").ifBlank { return }
        val result = PmActionDispatcher.execute(uri, PmActionDispatcher.Context(activity = act))
        if (!result.success && result.code != "BUSY" && result.code != "LOGIN_REQUIRED") {
            PmMessage.error(
                act,
                result.message?.takeIf { it.isNotBlank() } ?: act.getString(R.string.common_operation_failed),
            )
        }
    }

    private fun handleOpenAsk() {
        val act = activity ?: return
        if (!AccountSessionStore.read(act).loggedIn) {
            LoginActivity.start(act)
            return
        }
        askSheet?.dismiss()
        askSheet = QaAskBottomSheet(
            activity = act,
            viewModel = viewModel,
            onSubmitted = {
                askSheet = null
                openMineSheet()
            },
            onDismissed = { askSheet = null },
        ).also { it.show(viewModel.uiState.value) }
    }

    private fun handleOpenMine() {
        val act = activity ?: return
        if (!AccountSessionStore.read(act).loggedIn) {
            LoginActivity.start(act)
            return
        }
        openMineSheet()
    }

    private fun openMineSheet() {
        val act = activity ?: return
        mineSheet?.dismiss()
        viewModel.clearActiveMyQuestion()
        viewModel.loadMyQuestions(reset = true)
        mineSheet = QaMyQuestionsBottomSheet(
            activity = act,
            viewModel = viewModel,
            onOpenPublicFaq = { publicFaqId ->
                mineSheet?.dismiss()
                mineSheet = null
                openDetail(publicFaqId)
            },
            onDismissed = { mineSheet = null },
        ).also { it.show(viewModel.uiState.value) }
    }

    private fun openDetail(faqId: String) {
        if (isTabletSplit) {
            viewModel.openDetail(faqId)
            val idx = viewModel.uiState.value.items.indexOfFirst { it.id == faqId }
            if (idx >= 0) {
                binding.faqRecycler.smoothScrollToPosition(idx)
            }
            return
        }
        val act = activity ?: return
        detailSheet?.dismiss()
        viewModel.openDetail(faqId)
        detailSheet = QaDetailBottomSheet(
            activity = act,
            viewModel = viewModel,
            onDismissed = {
                detailSheet = null
                viewModel.closeDetail()
            },
        ).also { it.show(viewModel.uiState.value) }
    }

    // ==================== RecyclerView Adapter ====================

    private class FaqListAdapter(
        private val showHeader: Boolean,
        private val tabletSplitMode: Boolean,
        private val onKeywordChanged: (String) -> Unit,
        private val onKeywordSearchSubmit: () -> Unit,
        private val onAskClick: () -> Unit,
        private val onMineClick: () -> Unit,
        private val onItemClick: (QaPublicListItemDto) -> Unit,
        private val onLoadMoreClick: () -> Unit,
        private val onRetryClick: () -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var state: DiscoverFaqUiState = DiscoverFaqUiState()
        private var headerHolder: HeaderHolder? = null
        private val headerOffset: Int get() = if (showHeader) 1 else 0

        fun updateState(newState: DiscoverFaqUiState) {
            val prev = state
            state = newState
            headerHolder?.bind(newState)
            if (prev.items != newState.items ||
                prev.listLoading != newState.listLoading ||
                prev.listLoadingMore != newState.listLoadingMore ||
                prev.hasMore != newState.hasMore ||
                prev.listError != newState.listError ||
                prev.keyword != newState.keyword ||
                (tabletSplitMode && prev.activeQaId != newState.activeQaId)
            ) {
                notifyDataSetChanged()
            }
        }

        override fun getItemCount(): Int {
            val bodyCount = if (state.items.isEmpty()) 1 else state.items.size + if (state.hasMore) 1 else 0
            return headerOffset + bodyCount
        }

        override fun getItemViewType(position: Int): Int {
            if (showHeader && position == 0) return TYPE_HEADER
            if (state.items.isEmpty()) return TYPE_STATUS
            if (state.hasMore && position == itemCount - 1) return TYPE_LOAD_MORE
            return TYPE_ITEM
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            return when (viewType) {
                TYPE_HEADER -> HeaderHolder(ctx, onKeywordChanged, onKeywordSearchSubmit, onAskClick, onMineClick).also {
                    headerHolder = it
                }
                TYPE_STATUS -> StatusHolder(ctx, onRetryClick)
                TYPE_LOAD_MORE -> LoadMoreHolder(ctx, tabletSplitMode, onLoadMoreClick)
                else -> ItemHolder(ctx, tabletSplitMode, onItemClick)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is HeaderHolder -> holder.bind(state)
                is StatusHolder -> holder.bind(state)
                is LoadMoreHolder -> holder.bind(state.listLoadingMore)
                is ItemHolder -> {
                    val item = state.items[position - headerOffset]
                    holder.bind(item, selected = tabletSplitMode && item.id == state.activeQaId)
                }
            }
        }

        private class HeaderHolder(
            ctx: Context,
            onKeywordChanged: (String) -> Unit,
            onKeywordSearchSubmit: () -> Unit,
            onAskClick: () -> Unit,
            onMineClick: () -> Unit,
        ) : RecyclerView.ViewHolder(LinearLayout(ctx)) {
            private val searchInput: EditText
            private val clearBtn: ImageButton
            private val mineDot: View
            private var syncingText = false

            init {
                val root = itemView as LinearLayout
                val density = ctx.resources.displayMetrics.density
                fun dp(v: Int) = (v * density).roundToInt()

                root.orientation = LinearLayout.VERTICAL
                root.layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                root.setPadding(dp(16), dp(2), dp(16), dp(12))

                val searchBox = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40))
                    setPadding(dp(14), 0, dp(8), 0)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(999).toFloat()
                        setColor(ContextCompat.getColor(ctx, R.color.pm_sheet_surface))
                        setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
                    }
                }
                val searchIcon = ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_search_24)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        marginEnd = dp(8)
                    }
                }
                searchInput = EditText(ctx).apply {
                    hint = "搜索问题"
                    setHintTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                    textSize = 13.5f
                    background = null
                    isSingleLine = true
                    imeOptions = EditorInfo.IME_ACTION_SEARCH
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                    doAfterTextChanged { editable ->
                        if (syncingText) return@doAfterTextChanged
                        val text = editable?.toString().orEmpty()
                        clearBtn.isVisible = text.isNotEmpty()
                        onKeywordChanged(text)
                    }
                    setOnEditorActionListener { _, actionId, _ ->
                        if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                            onKeywordSearchSubmit()
                            true
                        } else {
                            false
                        }
                    }
                }
                clearBtn = ImageButton(ctx).apply {
                    setImageResource(R.drawable.ic_close_24dp)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted))
                    }
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    isVisible = false
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
                    setOnClickListener {
                        searchInput.text?.clear()
                        onKeywordSearchSubmit()
                    }
                }
                searchBox.addView(searchIcon)
                searchBox.addView(searchInput)
                searchBox.addView(clearBtn)
                root.addView(searchBox)

                val pillsRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(10) }
                }

                val skyTone = DiscoverSemanticPalette.tone(ctx, "sky")
                val brand = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)
                val askBtn = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, dp(39), 1f).apply { marginEnd = dp(9) }
                    background = GradientDrawable().apply {
                        cornerRadius = dp(13).toFloat()
                        setColor(skyTone.cardStart)
                        setStroke(dp(1).coerceAtLeast(1), skyTone.stroke)
                    }
                    addView(ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_add_24)
                        setColorFilter(brand)
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                    })
                    addView(TextView(ctx).apply {
                        text = "我要提问"
                        textSize = 13f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(brand)
                    })
                    setOnClickListener { onAskClick() }
                }

                mineDot = View(ctx).apply {
                    isVisible = false
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#10B981"))
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(6) }
                }

                val mineBtn = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, dp(39), 1f)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(13).toFloat()
                        setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted))
                        setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
                    }
                    addView(ImageView(ctx).apply {
                        setImageResource(R.drawable.ic_sider_feedback_24)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                    })
                    addView(TextView(ctx).apply {
                        text = "我的提问"
                        textSize = 13f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                    })
                    addView(mineDot)
                    setOnClickListener { onMineClick() }
                }

                pillsRow.addView(askBtn)
                pillsRow.addView(mineBtn)
                root.addView(pillsRow)
            }

            fun bind(state: DiscoverFaqUiState) {
                mineDot.isVisible = state.hasRepliedMine
                if (searchInput.text?.toString().orEmpty() != state.keyword) {
                    syncingText = true
                    searchInput.setText(state.keyword)
                    searchInput.setSelection(state.keyword.length)
                    syncingText = false
                }
                clearBtn.isVisible = state.keyword.isNotEmpty()
            }
        }

        private class ItemHolder(
            ctx: Context,
            private val tabletSplitMode: Boolean,
            private val onItemClick: (QaPublicListItemDto) -> Unit,
        ) : RecyclerView.ViewHolder(FrameLayout(ctx)) {
            private val cardFrame: FrameLayout
            private val selectedBar: View
            private val titleView: TextView
            private val officialTag: TextView
            private val askerView: TextView
            private val dateView: TextView
            private val commentGroup: LinearLayout
            private val commentCountView: TextView
            private val arrowView: ImageView
            private var currentItem: QaPublicListItemDto? = null

            private val surfaceColor = ContextCompat.getColor(ctx, R.color.pm_sheet_surface)
            private val hairlineColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline)
            private val brandColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand)
            private val brandSoftColor = ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft)
            private val density = ctx.resources.displayMetrics.density

            init {
                val wrapper = itemView as FrameLayout
                fun dp(v: Int) = (v * density).roundToInt()

                wrapper.layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                val sidePad = if (tabletSplitMode) 0 else dp(16)
                wrapper.setPadding(sidePad, 0, sidePad, dp(9))

                cardFrame = FrameLayout(ctx).apply {
                    isClickable = true
                    isFocusable = true
                    clipToOutline = true
                    setOnClickListener { currentItem?.let(onItemClick) }
                }

                selectedBar = View(ctx).apply {
                    isVisible = false
                    background = GradientDrawable().apply {
                        cornerRadii = floatArrayOf(0f, 0f, dp(4).toFloat(), dp(4).toFloat(), dp(4).toFloat(), dp(4).toFloat(), 0f, 0f)
                        setColor(brandColor)
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(4), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START).apply {
                        topMargin = dp(13)
                        bottomMargin = dp(13)
                    }
                }

                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(15), dp(13), dp(15), dp(13))
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }

                val topRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                }
                titleView = TextView(ctx).apply {
                    textSize = if (tabletSplitMode) 14f else 14.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(dp(3).toFloat(), 1f)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (!tabletSplitMode) marginEnd = dp(10)
                    }
                }
                arrowView = ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_chevron_right_24)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                    isVisible = !tabletSplitMode
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { topMargin = dp(2) }
                }
                topRow.addView(titleView)
                topRow.addView(arrowView)
                card.addView(topRow)

                val footRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(8) }
                }

                val leftMeta = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                officialTag = TextView(ctx).apply {
                    text = "官方"
                    textSize = 10f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(brandColor)
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(5).toFloat()
                        setColor(brandSoftColor)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                }
                askerView = TextView(ctx).apply {
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { marginEnd = dp(6) }
                }
                dateView = TextView(ctx).apply {
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                }
                leftMeta.addView(officialTag)
                leftMeta.addView(askerView)
                leftMeta.addView(dateView)

                commentGroup = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                commentGroup.addView(ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_sider_feedback_24)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                    layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(3) }
                })
                commentCountView = TextView(ctx).apply {
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                }
                commentGroup.addView(commentCountView)

                footRow.addView(leftMeta)
                footRow.addView(commentGroup)
                card.addView(footRow)
                cardFrame.addView(card)
                cardFrame.addView(selectedBar)
                wrapper.addView(cardFrame)
            }

            fun bind(item: QaPublicListItemDto, selected: Boolean) {
                currentItem = item
                titleView.text = item.title
                officialTag.isVisible = item.isOfficial
                val asker = item.askerName.trim()
                askerView.isVisible = !item.isOfficial && asker.isNotEmpty()
                askerView.text = asker
                dateView.text = QaTimeFormatter.formatDate(
                    item.answeredAt.takeIf { it > 0L } ?: item.updatedAt,
                )
                val showComments = item.isCommentable && item.commentCount > 0
                commentGroup.isVisible = showComments
                if (showComments) {
                    commentCountView.text = item.commentCount.toString()
                }
                selectedBar.isVisible = selected
                cardFrame.background = GradientDrawable().apply {
                    cornerRadius = (if (tabletSplitMode) 15f else 16f) * density
                    setColor(if (selected) brandSoftColor else surfaceColor)
                    setStroke(
                        (1f * density).roundToInt().coerceAtLeast(1),
                        if (selected) ColorUtils.setAlphaComponent(brandColor, 96) else hairlineColor,
                    )
                }
            }
        }

        private class StatusHolder(
            ctx: Context,
            private val onRetryClick: () -> Unit,
        ) : RecyclerView.ViewHolder(LinearLayout(ctx)) {
            private val msgView: TextView
            private val retryBtn: TextView

            init {
                val root = itemView as LinearLayout
                val density = ctx.resources.displayMetrics.density
                fun dp(v: Int) = (v * density).roundToInt()

                root.orientation = LinearLayout.VERTICAL
                root.gravity = Gravity.CENTER
                root.setPadding(dp(24), dp(48), dp(24), dp(48))
                root.layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                msgView = TextView(ctx).apply {
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_tertiary))
                    gravity = Gravity.CENTER
                }
                retryBtn = TextView(ctx).apply {
                    text = "重试"
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand))
                    setPadding(dp(18), dp(8), dp(18), dp(8))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(999).toFloat()
                        setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_brand_soft))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(12) }
                    setOnClickListener { onRetryClick() }
                }
                root.addView(msgView)
                root.addView(retryBtn)
            }

            fun bind(state: DiscoverFaqUiState) {
                when {
                    state.listLoading -> {
                        msgView.text = "正在加载问答…"
                        retryBtn.isVisible = false
                    }
                    !state.listError.isNullOrBlank() -> {
                        msgView.text = state.listError
                        retryBtn.isVisible = true
                    }
                    state.keyword.isNotBlank() -> {
                        msgView.text = "未找到相关问题"
                        retryBtn.isVisible = false
                    }
                    else -> {
                        msgView.text = "暂无公开问答"
                        retryBtn.isVisible = false
                    }
                }
            }
        }

        private class LoadMoreHolder(
            ctx: Context,
            tabletSplitMode: Boolean,
            onLoadMoreClick: () -> Unit,
        ) : RecyclerView.ViewHolder(FrameLayout(ctx)) {
            private val btn: TextView

            init {
                val wrapper = itemView as FrameLayout
                val density = ctx.resources.displayMetrics.density
                fun dp(v: Int) = (v * density).roundToInt()

                wrapper.layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                val sidePad = if (tabletSplitMode) 0 else dp(16)
                wrapper.setPadding(sidePad, dp(4), sidePad, dp(12))
                btn = TextView(ctx).apply {
                    text = "加载更多"
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(12).toFloat()
                        setColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_surface_muted))
                        setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.mine_refreshed_hairline))
                    }
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38))
                    setOnClickListener { onLoadMoreClick() }
                }
                wrapper.addView(btn)
            }

            fun bind(loading: Boolean) {
                btn.isEnabled = !loading
                btn.text = if (loading) "正在加载…" else "加载更多"
                btn.alpha = if (loading) 0.6f else 1f
            }
        }

        private companion object {
            const val TYPE_HEADER = 0
            const val TYPE_ITEM = 1
            const val TYPE_STATUS = 2
            const val TYPE_LOAD_MORE = 3
        }
    }
}
