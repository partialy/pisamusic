package cn.partialy.pm.ui.lyricmatch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.databinding.ItemLyricMatchDeckCardBinding
import cn.partialy.pm.databinding.ItemLyricMatchStatusCardBinding
import cn.partialy.pm.utils.SongCoverUrl
import coil.dispose
import coil.load
import com.google.android.material.color.MaterialColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * iOS 后台风格卡片堆叠舞台：不透明实心渐变卡片 + 纯阴影层级 + 弹性左右滑动切换 + 线性展开查看全部歌词。
 * - 3 张候选：默认第 1 候选居中（索引 1），左右各露出一张；
 * - 2 张候选：第 1 候选居中（索引 0），隐藏左侧，仅右侧露出一张；
 * - 1 张候选 / 加载 / 异常：居中单卡。
 */
internal class LyricMatchCardDeckView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    var onUseCard: ((LyricMatchCardItem) -> Unit)? = null
    var onFocusChanged: ((index: Int, total: Int) -> Unit)? = null
    var onExpandProgressChanged: ((progress: Float) -> Unit)? = null

    val isExpanded: Boolean
        get() = expanded

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val cardHeightPx = (308f * density).roundToInt()
    private val dragSpanPx = 220f * density
    private val swipeVelocityThreshold = 450f * density
    private val shadowColor = ContextCompat.getColor(context, R.color.lyric_match_card_shadow)
    private val activeExpandTint = ContextCompat.getColor(context, R.color.blue_selected)
    private val secondaryExpandTint = MaterialColors.getColor(
        this,
        android.R.attr.textColorSecondary,
        Color.GRAY,
    )

    private val cardBindings = mutableListOf<ItemLyricMatchDeckCardBinding>()
    private var displayedCards: List<LyricMatchCardItem> = emptyList()
    private var statusBinding: ItemLyricMatchStatusCardBinding? = null
    private var currentState: LyricMatchDeckState = LyricMatchDeckState.Loading
    private var isSaving: Boolean = false

    private var focusIndex: Float = 0f
    private var lastReportedIndex: Int = -1
    private var focusAnimator: ValueAnimator? = null

    private var expanded: Boolean = false
    private var expandProgress: Float = 0f
    private var expandAnimator: ValueAnimator? = null

    private var hasAnchors: Boolean = false
    private var collapsedTopPx: Int = 0
    private var collapsedBottomPx: Int = 0
    private var expandedTopPx: Int = 0
    private var expandedBottomPx: Int = 0
    private var horizontalInsetPx: Int = (16f * density).roundToInt()

    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var isDragging = false

    init {
        clipChildren = false
        clipToPadding = false
    }

    fun setBoundsAnchors(
        collapsedTop: Int,
        collapsedBottom: Int,
        expandedTop: Int,
        expandedBottom: Int,
        horizontalInset: Int,
    ) {
        if (hasAnchors &&
            collapsedTopPx == collapsedTop &&
            collapsedBottomPx == collapsedBottom &&
            expandedTopPx == expandedTop &&
            expandedBottomPx == expandedBottom &&
            horizontalInsetPx == horizontalInset
        ) {
            return
        }
        hasAnchors = true
        collapsedTopPx = collapsedTop
        collapsedBottomPx = collapsedBottom
        expandedTopPx = expandedTop
        expandedBottomPx = expandedBottom
        horizontalInsetPx = horizontalInset
        applyStatusCardTransform()
        applyCardTransforms()
    }

    fun render(state: LyricMatchDeckState, saving: Boolean) {
        currentState = state
        isSaving = saving
        focusAnimator?.cancel()
        focusAnimator = null
        resetExpandImmediate()

        when (state) {
            LyricMatchDeckState.Loading -> showStatusCard(loading = true)
            LyricMatchDeckState.Empty -> showStatusCard(loading = false)
            is LyricMatchDeckState.Failed -> showStatusCard(loading = false, kind = state.kind)
            is LyricMatchDeckState.Ready -> showCandidateCards(state.cards)
        }
    }

    fun updateSaving(saving: Boolean) {
        isSaving = saving
        cardBindings.forEach { binding ->
            binding.cardUseButton.isEnabled = !saving
            binding.cardUseButton.alpha = if (saving) 0.55f else 1f
            binding.cardExpandButton.isEnabled = !saving
        }
    }

    fun animateToIndex(targetIndex: Int) {
        if (displayedCards.isEmpty() || expanded || expandProgress > 0.01f) return
        val clamped = targetIndex.coerceIn(0, displayedCards.lastIndex)
        animateFocusTo(clamped.toFloat())
        reportFocusIfChanged(clamped, displayedCards.size)
    }

    fun collapseIfExpanded(): Boolean {
        if (!expanded && expandProgress <= 0.01f) return false
        setExpanded(false)
        return true
    }

    fun resetExpandImmediate() {
        expandAnimator?.cancel()
        expandAnimator = null
        if (expanded || expandProgress != 0f) {
            expanded = false
            expandProgress = 0f
            onExpandProgressChanged?.invoke(0f)
        }
    }

    fun release() {
        focusAnimator?.cancel()
        focusAnimator = null
        expandAnimator?.cancel()
        expandAnimator = null
        velocityTracker?.recycle()
        velocityTracker = null
        clearDeckViews()
        onUseCard = null
        onFocusChanged = null
        onExpandProgressChanged = null
    }

    private fun applyCardShadowSurface(card: View) {
        card.outlineProvider = ViewOutlineProvider.BACKGROUND
        card.clipToOutline = true
        card.outlineSpotShadowColor = shadowColor
        card.outlineAmbientShadowColor = shadowColor
    }

    private fun showStatusCard(loading: Boolean, kind: PmStateKind = PmStateKind.SEARCH_EMPTY) {
        clearDeckViews()
        displayedCards = emptyList()
        focusIndex = 0f
        lastReportedIndex = -1
        val binding = ItemLyricMatchStatusCardBinding.inflate(LayoutInflater.from(context), this, false)
        applyCardShadowSurface(binding.root)
        binding.root.elevation = 20f * density
        binding.root.translationZ = 0f
        binding.loadingGroup.isVisible = loading
        binding.emptyGroup.isVisible = !loading
        binding.emptyImage.stateKind = kind
        binding.emptyText.setText(when (kind) {
            PmStateKind.NETWORK -> R.string.pm_state_network_title
            PmStateKind.ERROR -> R.string.pm_state_error_title
            else -> R.string.lyric_match_empty_card_hint
        })
        statusBinding = binding
        addView(binding.root, LayoutParams(collapsedCardWidth(), cardHeightPx, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        applyStatusCardTransform()
        onFocusChanged?.invoke(0, 0)
    }

    private fun applyStatusCardTransform() {
        val statusRoot = statusBinding?.root ?: return
        val w = collapsedCardWidth()
        val lp = statusRoot.layoutParams
        if (lp != null && (lp.width != w || lp.height != cardHeightPx)) {
            lp.width = w
            lp.height = cardHeightPx
            statusRoot.layoutParams = lp
        }
        statusRoot.translationY = collapsedCenterY() - cardHeightPx / 2f
    }

    private fun showCandidateCards(cards: List<LyricMatchCardItem>) {
        clearDeckViews()
        displayedCards = if (cards.size == 3) {
            listOf(cards[1], cards[0], cards[2])
        } else {
            cards
        }
        val initialFocus = if (displayedCards.size == 3) 1 else 0
        focusIndex = initialFocus.toFloat()
        lastReportedIndex = -1

        val inflater = LayoutInflater.from(context)
        val initWidth = collapsedCardWidth()
        displayedCards.forEachIndexed { idx, item ->
            val b = ItemLyricMatchDeckCardBinding.inflate(inflater, this, false)
            applyCardShadowSurface(b.root)
            bindCardContent(b, item, idx)
            cardBindings.add(b)
            addView(b.root, LayoutParams(initWidth, cardHeightPx, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }
        applyCardTransforms()
        reportFocusIfChanged(initialFocus, displayedCards.size)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindCardContent(
        b: ItemLyricMatchDeckCardBinding,
        item: LyricMatchCardItem,
        idx: Int,
    ) {
        val row = item.row
        b.cardTitle.text = row.title
        b.cardArtist.text = row.artist

        val durationText = row.durationSec?.takeIf { it > 0 }?.let {
            String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60)
        }
        val modeText = context.getString(
            if (item.preview.hasWordTiming) R.string.lyric_match_word else R.string.lyric_match_line,
        )
        b.cardMetaBadge.text = listOfNotNull(durationText, modeText).joinToString(" · ")

        val coverUrl = SongCoverUrl.getSongCover(row.source, row.coverUrl, SongCoverUrl.SIZE_MEDIUM)
        b.cardCover.load(coverUrl.ifBlank { R.drawable.default_music_cover }) {
            placeholder(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
            crossfade(150)
        }

        val lineViews = listOf(b.lyricLine1, b.lyricLine2, b.lyricLine3, b.lyricLine4, b.lyricLine5)
        lineViews.forEachIndexed { lineIdx, textView ->
            val line = item.previewLines.getOrNull(lineIdx)
            if (line.isNullOrBlank()) {
                textView.text = ""
                textView.visibility = if (lineIdx == 0) View.VISIBLE else View.GONE
            } else {
                textView.text = line
                textView.visibility = View.VISIBLE
            }
        }

        b.cardFullLyricsList.layoutManager = LinearLayoutManager(context)
        b.cardFullLyricsList.adapter = FullLyricsAdapter(item.allLines)
        b.cardFullLyricsList.setOnTouchListener { view, event ->
            if (expanded || expandProgress > 0.05f) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
            }
            false
        }

        b.cardUseButton.isEnabled = !isSaving
        b.cardUseButton.alpha = if (isSaving) 0.55f else 1f
        b.cardExpandButton.isEnabled = !isSaving
        updateExpandButtonAppearance(b, isExpandedState = false)

        b.root.setOnClickListener {
            if (isSaving || expanded || expandProgress > 0.02f) return@setOnClickListener
            val focusedIdx = currentFocusedIndex()
            if (idx != focusedIdx) {
                animateToIndex(idx)
            }
        }
        b.cardExpandButton.setOnClickListener {
            if (isSaving) return@setOnClickListener
            val focusedIdx = currentFocusedIndex()
            if (idx != focusedIdx) {
                if (!expanded && expandProgress <= 0.02f) {
                    animateToIndex(idx)
                }
                return@setOnClickListener
            }
            setExpanded(!expanded)
        }
        b.cardUseButton.setOnClickListener {
            if (isSaving) return@setOnClickListener
            val focusedIdx = currentFocusedIndex()
            if (idx != focusedIdx) {
                if (!expanded && expandProgress <= 0.02f) {
                    animateToIndex(idx)
                }
            } else {
                onUseCard?.invoke(item)
            }
        }
    }

    private fun setExpanded(expand: Boolean) {
        if (displayedCards.isEmpty() || expanded == expand) return
        focusAnimator?.cancel()
        focusAnimator = null
        val targetIndex = currentFocusedIndex()
        focusIndex = targetIndex.toFloat()

        expanded = expand
        val focusedBinding = cardBindings.getOrNull(targetIndex)
        if (focusedBinding != null) {
            updateExpandButtonAppearance(focusedBinding, expand)
            if (expand) {
                focusedBinding.cardFullLyricsList.scrollToPosition(0)
            }
        }

        expandAnimator?.cancel()
        val targetProgress = if (expand) 1f else 0f
        if (!animationsEnabled()) {
            expandProgress = targetProgress
            applyCardTransforms()
            onExpandProgressChanged?.invoke(expandProgress)
            return
        }
        expandAnimator = ValueAnimator.ofFloat(expandProgress, targetProgress).apply {
            duration = 260L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                expandProgress = anim.animatedValue as Float
                applyCardTransforms()
                onExpandProgressChanged?.invoke(expandProgress)
            }
            start()
        }
    }

    private fun updateExpandButtonAppearance(b: ItemLyricMatchDeckCardBinding, isExpandedState: Boolean) {
        b.cardExpandButton.setImageResource(
            if (isExpandedState) R.drawable.ic_scale_min_24 else R.drawable.ic_scale_max_24,
        )
        b.cardExpandButton.imageTintList = ColorStateList.valueOf(
            if (isExpandedState) activeExpandTint else secondaryExpandTint,
        )
        b.cardExpandButton.contentDescription = context.getString(
            if (isExpandedState) R.string.lyric_match_collapse_card else R.string.lyric_match_expand_card,
        )
    }

    private fun clearDeckViews() {
        cardBindings.forEach {
            it.cardCover.dispose()
            it.cardFullLyricsList.adapter = null
        }
        cardBindings.clear()
        statusBinding = null
        removeAllViews()
    }

    private fun stageWidth(): Int = if (width > 0) width else resources.displayMetrics.widthPixels

    private fun collapsedCardWidth(): Int {
        return (stageWidth() - (56f * density).roundToInt())
            .coerceAtMost((288f * density).roundToInt())
            .coerceAtLeast((220f * density).roundToInt())
    }

    private fun collapsedCenterY(): Float {
        return if (hasAnchors) {
            (collapsedTopPx + collapsedBottomPx) / 2f
        } else {
            val h = if (height > 0) height.toFloat() else (356f * density)
            h / 2f
        }
    }

    private fun expandedCardWidth(): Int {
        return (stageWidth() - horizontalInsetPx * 2).coerceAtLeast(collapsedCardWidth())
    }

    private fun expandedCardHeight(): Int {
        return if (hasAnchors) {
            (expandedBottomPx - expandedTopPx).coerceAtLeast(cardHeightPx)
        } else {
            cardHeightPx
        }
    }

    private fun expandedCenterY(): Float {
        return if (hasAnchors) {
            (expandedTopPx + expandedBottomPx) / 2f
        } else {
            collapsedCenterY()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || w == oldw) return
        applyStatusCardTransform()
        applyCardTransforms()
    }

    private fun isInCollapsedCardTouchArea(y: Float): Boolean {
        if (!hasAnchors) return true
        return y >= collapsedTopPx && y <= collapsedBottomPx
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (currentState !is LyricMatchDeckState.Ready || displayedCards.size <= 1 || isSaving) return false
        if (expanded || expandProgress > 0.02f) return false

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isInCollapsedCardTouchArea(ev.y)) return false
                focusAnimator?.cancel()
                downX = ev.x
                downY = ev.y
                lastTouchX = ev.x
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!isInCollapsedCardTouchArea(downY)) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                    isDragging = true
                    lastTouchX = ev.x
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                velocityTracker?.recycle()
                velocityTracker = null
                isDragging = false
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (currentState !is LyricMatchDeckState.Ready || displayedCards.size <= 1 || isSaving) return false
        if (expanded || expandProgress > 0.02f) return false

        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(event)

        val maxIdx = displayedCards.lastIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isInCollapsedCardTouchArea(event.y)) return false
                focusAnimator?.cancel()
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastTouchX
                lastTouchX = event.x
                if (!isDragging && abs(event.x - downX) > touchSlop) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (isDragging) {
                    val deltaIdx = -dx / dragSpanPx
                    val outOfBounds = (focusIndex < 0f && deltaIdx < 0f) ||
                        (focusIndex > maxIdx && deltaIdx > 0f)
                    val dampedDelta = if (outOfBounds) deltaIdx * 0.28f else deltaIdx
                    focusIndex = (focusIndex + dampedDelta).coerceIn(-0.35f, maxIdx + 0.35f)
                    applyCardTransforms()
                    reportFocusIfChanged(currentFocusedIndex(), displayedCards.size)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val tracker = velocityTracker
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                val clampedRound = focusIndex.coerceIn(0f, maxIdx.toFloat()).roundToInt()
                val target = when {
                    vx < -swipeVelocityThreshold -> (clampedRound + 1).coerceIn(0, maxIdx)
                    vx > swipeVelocityThreshold -> (clampedRound - 1).coerceIn(0, maxIdx)
                    else -> clampedRound
                }
                isDragging = false
                animateFocusTo(target.toFloat())
                reportFocusIfChanged(target, displayedCards.size)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun animateFocusTo(target: Float) {
        focusAnimator?.cancel()
        if (!animationsEnabled()) {
            focusIndex = target
            applyCardTransforms()
            return
        }
        val start = focusIndex
        if (abs(start - target) < 0.001f) {
            focusIndex = target
            applyCardTransforms()
            return
        }
        focusAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = 320L
            interpolator = OvershootInterpolator(0.95f)
            addUpdateListener { anim ->
                focusIndex = anim.animatedValue as Float
                applyCardTransforms()
            }
            start()
        }
    }

    private fun applyCardTransforms() {
        val count = cardBindings.size
        if (count == 0) return

        val cWidth = collapsedCardWidth()
        val cHeight = cardHeightPx
        val cCenterY = collapsedCenterY()
        val eWidth = expandedCardWidth()
        val eHeight = expandedCardHeight()
        val eCenterY = expandedCenterY()
        val focusedIdx = currentFocusedIndex()
        val p = expandProgress.coerceIn(0f, 1f)

        cardBindings.forEachIndexed { idx, binding ->
            val card = binding.root
            val relativeOffset = idx - focusIndex
            val absOffset = abs(relativeOffset)
            val cardScale = (1f - absOffset * 0.12f).coerceIn(0.80f, 1f)
            val clampedOffset = absOffset.coerceIn(0f, 1f)
            val baseAlpha = 1f - clampedOffset * 0.30f
            val shadowElevation = (20f - absOffset * 5f).coerceAtLeast(4f) * density

            card.rotationY = 0f
            card.rotation = 0f
            card.translationZ = 0f

            if (idx == focusedIdx && p > 0f) {
                val targetW = lerp(cWidth.toFloat(), eWidth.toFloat(), p).roundToInt()
                val targetH = lerp(cHeight.toFloat(), eHeight.toFloat(), p).roundToInt()
                val lp = card.layoutParams
                if (lp != null && (lp.width != targetW || lp.height != targetH)) {
                    lp.width = targetW
                    lp.height = targetH
                    card.layoutParams = lp
                }
                val centerY = lerp(cCenterY, eCenterY, p)
                val baseTop = centerY - targetH / 2f
                card.visibility = View.VISIBLE
                card.translationX = relativeOffset * 68f * density * (1f - p)
                card.translationY = baseTop + absOffset * 8f * density * (1f - p)
                val s = lerp(cardScale, 1f, p)
                card.scaleX = s
                card.scaleY = s
                card.alpha = lerp(baseAlpha, 1f, p)
                card.elevation = shadowElevation

                binding.cardLyricsContainer.alpha = (1f - p * 2f).coerceIn(0f, 1f)
                binding.cardLyricsContainer.isVisible = p < 0.6f
                binding.cardFullLyricsList.alpha = ((p - 0.35f) / 0.65f).coerceIn(0f, 1f)
                binding.cardFullLyricsList.isVisible = p > 0.05f
            } else {
                val lp = card.layoutParams
                if (lp != null && (lp.width != cWidth || lp.height != cHeight)) {
                    lp.width = cWidth
                    lp.height = cHeight
                    card.layoutParams = lp
                }
                val baseTop = cCenterY - cHeight / 2f
                card.translationX = relativeOffset * 68f * density
                card.translationY = baseTop + absOffset * 8f * density
                card.scaleX = cardScale
                card.scaleY = cardScale
                card.elevation = shadowElevation

                if (p > 0f) {
                    card.alpha = baseAlpha * (1f - p)
                    card.visibility = if (p >= 0.99f) View.INVISIBLE else View.VISIBLE
                } else {
                    card.alpha = baseAlpha
                    card.visibility = View.VISIBLE
                }

                binding.cardLyricsContainer.alpha = 1f
                binding.cardLyricsContainer.isVisible = true
                binding.cardFullLyricsList.alpha = 0f
                binding.cardFullLyricsList.isVisible = false
            }
        }
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float {
        return start + (end - start) * fraction
    }

    private fun currentFocusedIndex(): Int {
        val count = cardBindings.size
        if (count == 0) return 0
        return focusIndex.roundToInt().coerceIn(0, count - 1)
    }

    private fun reportFocusIfChanged(index: Int, total: Int) {
        if (index != lastReportedIndex) {
            lastReportedIndex = index
            onFocusChanged?.invoke(index, total)
        }
    }

    private fun animationsEnabled(): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return scale > 0f
    }

    private class FullLyricsAdapter(
        private val lines: List<LyricMatchTimedLine>,
    ) : RecyclerView.Adapter<FullLyricsAdapter.LineHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LineHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_lyric_match_full_line, parent, false)
            return LineHolder(view)
        }

        override fun onBindViewHolder(holder: LineHolder, position: Int) {
            val item = lines[position]
            holder.timeView.text = item.timeText
            holder.textView.text = item.text
        }

        override fun getItemCount(): Int = lines.size

        class LineHolder(view: View) : RecyclerView.ViewHolder(view) {
            val timeView: TextView = view.findViewById(R.id.fullLyricTime)
            val textView: TextView = view.findViewById(R.id.fullLyricText)
        }
    }
}
