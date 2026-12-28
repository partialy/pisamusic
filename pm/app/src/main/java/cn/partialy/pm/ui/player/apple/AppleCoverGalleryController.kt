package cn.partialy.pm.ui.player.apple

import android.annotation.SuppressLint
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.player.cdswitcher.ClassicCdDeckMath
import cn.partialy.pm.utils.SongCoverUrl
import coil.imageLoader
import coil.request.Disposable
import coil.request.ImageRequest
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 类 Apple Music 播放页竖屏「3D 内凹弧面大封面画廊切歌」控制器：
 * - 居中主封面完整正向展示，两侧相邻封面以温和 3D 透视折转并无缝藏于主封面背面，带柔和景深虚化；
 * - 每张卡片佩戴极窄透明玻璃外框，底边留出 7dp 悬浮间隔并附带随动镜像倒影；
 * - 异步复用 [LocalMediaCoverRepository] 解析本地音频内嵌与匹配封面，避免非当前本地曲目退化为默认图；
 * - 支持进出转场隐藏居中卡并驱动两侧封面滑入滑出，与外部 [coverCard] 共享元素无缝衔接；
 * - 在 padding / 队列变化后自动校准 LinearLayoutManager 居中偏移，根治首次进入错位。
 */
internal class AppleCoverGalleryController(
    private val pager: ViewPager2,
    private val counterChip: TextView,
    private val localMediaCovers: LocalMediaCoverRepository,
    private val scope: CoroutineScope,
    private val canSwitchTrack: () -> Boolean,
    private val onCommitSong: (SongInfo) -> Unit,
    private val onSwitchDenied: () -> Unit,
    private val onDoubleTapCenter: () -> Unit,
    private val onLongPressCenter: () -> Unit = onDoubleTapCenter,
) {
    private val density = pager.resources.displayMetrics.density
    private val reflectionGapPx = AppleCoverGalleryMath.REFLECTION_GAP_DP * density
    private val decelInterpolator = DecelerateInterpolator(2.6f)
    private val flingInterpolator = Interpolator { t -> ClassicCdDeckMath.evaluateFlingEasing(t) }
    private val adapter = GalleryAdapter()

    private var songs: List<SongInfo> = emptyList()
    private var songKeys: List<String> = emptyList()
    private var localCoverVersions: Map<String, Long> = emptyMap()
    private var activePlayingIndex = -1
    private var isGalleryActive = false
    private var hideCenterCard = false
    private var sideRevealProgress = 1f
    private var morphActive = false
    private var morphSideReveal = 1f
    private var morphCenterReflectionAlpha = 1f
    private var scrollState = ViewPager2.SCROLL_STATE_IDLE
    private var suppressSettleCommit = false
    private var lastHapticPosition = -1
    private var lastHapticTimeMs = 0L
    private var isFingerDown = false
    private var dragStartFloatPos = 0f
    private var lastScrolledFloatPos = 0f
    private var pendingCommitRunnable: Runnable? = null
    private var galleryCardSizePx = (234f * density).roundToInt()
    private var reflectionHeightPx = (58f * density).roundToInt()
    private var lastViewportWidthPx = 0
    private var lastViewportHeightPx = 0
    private var pendingAlignmentPosted = false

    val cardSizePx: Int get() = galleryCardSizePx
    val reflectionSizePx: Int get() = reflectionHeightPx
    val galleryCenterOffsetYPx: Float
        get() = AppleCoverGalleryMath.computeGalleryCardCenterOffsetYPx(
            reflectionGapPx = reflectionGapPx,
            reflectionHeightPx = reflectionHeightPx.toFloat(),
        )

    private val rvLayoutChangeListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (scrollState == ViewPager2.SCROLL_STATE_IDLE && songs.isNotEmpty()) {
            val rv = innerRecyclerView() ?: return@OnLayoutChangeListener
            val targetIdx = resolveDesiredIdleIndex()
            if (targetIdx !in songs.indices) return@OnLayoutChangeListener
            val lm = rv.layoutManager as? LinearLayoutManager ?: return@OnLayoutChangeListener
            val targetView = lm.findViewByPosition(targetIdx)
            if (targetView == null || abs(targetView.left - rv.paddingLeft) > 1) {
                scheduleRealignCurrentPage()
            } else {
                syncAttachedChildrenVisuals()
            }
        }
    }

    private val rvTouchMonitor = object : RecyclerView.SimpleOnItemTouchListener() {
        override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isFingerDown = true
                    cancelPendingCommit()
                    dragStartFloatPos = computeExactScrollPosition(rv)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isFingerDown = false
                    if (scrollState == ViewPager2.SCROLL_STATE_IDLE) {
                        scheduleCommitAfterDebounce()
                    }
                }
            }
            return false
        }
    }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            if (songs.isEmpty()) return
            val exactPos = position + positionOffset
            lastScrolledFloatPos = exactPos
            val nearest = exactPos.roundToInt().coerceIn(0, songs.lastIndex)
            updateCounterChip(nearest)
            if (isGalleryActive &&
                !hideCenterCard &&
                !suppressSettleCommit &&
                scrollState != ViewPager2.SCROLL_STATE_IDLE &&
                nearest != lastHapticPosition
            ) {
                lastHapticPosition = nearest
                val now = SystemClock.uptimeMillis()
                if (now - lastHapticTimeMs >= HAPTIC_MIN_INTERVAL_MS) {
                    lastHapticTimeMs = now
                    pager.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }

        override fun onPageSelected(position: Int) {
            updateCounterChip(position)
            if (isGalleryActive &&
                !hideCenterCard &&
                !suppressSettleCommit &&
                scrollState != ViewPager2.SCROLL_STATE_IDLE &&
                position != lastHapticPosition
            ) {
                lastHapticPosition = position
                val now = SystemClock.uptimeMillis()
                if (now - lastHapticTimeMs >= HAPTIC_MIN_INTERVAL_MS) {
                    lastHapticTimeMs = now
                    pager.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        }

        override fun onPageScrollStateChanged(state: Int) {
            scrollState = state
            when (state) {
                ViewPager2.SCROLL_STATE_DRAGGING -> {
                    isFingerDown = true
                    cancelPendingCommit()
                    innerRecyclerView()?.let { rv ->
                        dragStartFloatPos = computeExactScrollPosition(rv)
                    }
                }
                ViewPager2.SCROLL_STATE_SETTLING -> {
                    isFingerDown = false
                    cancelPendingCommit()
                }
                ViewPager2.SCROLL_STATE_IDLE -> {
                    if (suppressSettleCommit) {
                        suppressSettleCommit = false
                        return
                    }
                    if (!isFingerDown) {
                        scheduleCommitAfterDebounce()
                    }
                }
            }
        }
    }

    init {
        pager.adapter = adapter
        pager.orientation = ViewPager2.ORIENTATION_HORIZONTAL
        pager.offscreenPageLimit = 2
        pager.isUserInputEnabled = false
        pager.clipChildren = false
        pager.clipToPadding = false
        innerRecyclerView()?.apply {
            clipChildren = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addOnLayoutChangeListener(rvLayoutChangeListener)
            addOnItemTouchListener(rvTouchMonitor)
            @SuppressLint("ClickableViewAccessibility")
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        isFingerDown = true
                        cancelPendingCommit()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isFingerDown = false
                        if (scrollState == ViewPager2.SCROLL_STATE_IDLE) {
                            scheduleCommitAfterDebounce()
                        }
                    }
                }
                false
            }
            onFlingListener = object : RecyclerView.OnFlingListener() {
                override fun onFling(velocityX: Int, velocityY: Int): Boolean =
                    handleGalleryFling(this@apply, velocityX)
            }
        }
        pager.setPageTransformer { page, position ->
            applyPageTransform(page, position)
        }
        pager.registerOnPageChangeCallback(pageChangeCallback)
    }

    fun setGalleryActive(active: Boolean) {
        isGalleryActive = active
        if (!active) {
            cancelPendingCommit()
        }
        pager.isUserInputEnabled = active && !hideCenterCard && sideRevealProgress >= 0.99f && !morphActive
        if (active && activePlayingIndex in songs.indices) {
            snapToIndex(activePlayingIndex)
            realignCurrentPage(forceScroll = true)
            scheduleRealignCurrentPage()
        } else {
            pager.post {
                pager.requestTransform()
                syncAttachedChildrenVisuals()
            }
        }
    }

    /**
     * 共享元素转场驱动接口：
     * - [centerHidden]=true 时隐藏画廊居中卡，由外部大封面本体接管视觉；
     * - [sideReveal] 在 0f..1f 区间内驱动左右相邻 3D 卡片从屏幕边缘滑入/退回。
     */
    fun setTransitionState(centerHidden: Boolean, sideReveal: Float) {
        hideCenterCard = centerHidden
        if (centerHidden) {
            cancelPendingCommit()
        }
        sideRevealProgress = sideReveal.coerceIn(0f, 1f)
        pager.isUserInputEnabled = isGalleryActive && !hideCenterCard && sideRevealProgress >= 0.99f && !morphActive
        syncAttachedChildrenVisuals()
    }

    /** 播放器收放转场专用接口：仅隐藏居中封面本体，保留倒影独立淡出并独立驱动侧封退场。 */
    fun setMorphState(
        morphing: Boolean,
        sideReveal: Float,
        centerReflectionAlpha: Float,
    ) {
        val nextSide = sideReveal.coerceIn(0f, 1f)
        val nextRefl = centerReflectionAlpha.coerceIn(0f, 1f)
        if (morphActive == morphing &&
            abs(morphSideReveal - nextSide) < 0.001f &&
            abs(morphCenterReflectionAlpha - nextRefl) < 0.001f
        ) {
            return
        }
        morphActive = morphing
        morphSideReveal = nextSide
        morphCenterReflectionAlpha = nextRefl
        if (morphing) {
            cancelPendingCommit()
        }
        pager.isUserInputEnabled = isGalleryActive && !hideCenterCard && sideRevealProgress >= 0.99f && !morphActive
        syncAttachedChildrenVisuals()
    }

    data class GalleryCenterSnapshot(
        val cardView: View,
        val cornerRadiusPx: Float,
        val drawable: Drawable?,
    )

    /** 读取当前居中画廊卡片的真实封面 View、圆角与已解码图片。 */
    fun findCenterCardSnapshot(): GalleryCenterSnapshot? {
        val rv = innerRecyclerView() ?: return null
        val lm = rv.layoutManager as? LinearLayoutManager ?: return null
        val targetIdx = resolveDesiredIdleIndex()
        if (targetIdx !in songs.indices) return null
        val itemView = lm.findViewByPosition(targetIdx) ?: return null
        val holder = rv.getChildViewHolder(itemView) as? GalleryViewHolder ?: return null
        return holder.createCenterSnapshot()
    }

    fun updateGeometry(portraitCoverWidthPx: Int, viewportWidthPx: Int, viewportHeightPx: Int) {
        if (portraitCoverWidthPx <= 0 || viewportWidthPx <= 0) return
        val maxByWidth = (viewportWidthPx * GALLERY_VIEWPORT_WIDTH_RATIO).roundToInt()
        val maxByPortrait = (portraitCoverWidthPx * GALLERY_PORTRAIT_WIDTH_RATIO).roundToInt()
        val maxByHeight = if (viewportHeightPx > 0) {
            ((viewportHeightPx - reflectionGapPx - 8f * density) /
                (1f + AppleCoverGalleryMath.GALLERY_REFLECTION_HEIGHT_RATIO)).roundToInt()
        } else {
            maxByWidth
        }
        val newCardSize = minOf(maxByWidth, maxByPortrait, maxByHeight)
            .coerceIn((164f * density).roundToInt(), (320f * density).roundToInt())
        val newReflectionH = (newCardSize * AppleCoverGalleryMath.GALLERY_REFLECTION_HEIGHT_RATIO).roundToInt()
            .coerceAtLeast((38f * density).roundToInt())

        val sizeChanged = newCardSize != galleryCardSizePx || newReflectionH != reflectionHeightPx
        val viewportChanged = viewportWidthPx != lastViewportWidthPx || viewportHeightPx != lastViewportHeightPx
        if (!sizeChanged && !viewportChanged) return

        galleryCardSizePx = newCardSize
        reflectionHeightPx = newReflectionH
        lastViewportWidthPx = viewportWidthPx
        lastViewportHeightPx = viewportHeightPx

        val sidePadding = ((viewportWidthPx - galleryCardSizePx) / 2).coerceAtLeast(0)
        innerRecyclerView()?.let { rv ->
            if (rv.paddingLeft != sidePadding || rv.paddingRight != sidePadding) {
                rv.setPadding(sidePadding, 0, sidePadding, 0)
            }
            if (sizeChanged) {
                for (i in 0 until rv.childCount) {
                    val holder = rv.getChildViewHolder(rv.getChildAt(i)) as? GalleryViewHolder
                    holder?.applyCardSize(galleryCardSizePx, reflectionHeightPx)
                }
            }
        }
        realignCurrentPage(forceScroll = true)
        scheduleRealignCurrentPage()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun submitQueue(
        newSongs: List<SongInfo>,
        currentSongKey: String?,
        fallbackIndex: Int,
    ) {
        val newKeys = newSongs.map(::songIdentityKey)
        val listChanged = newKeys != songKeys
        songs = newSongs
        songKeys = newKeys
        activePlayingIndex = AppleCoverGalleryMath.resolveCurrentIndex(
            songKeys = newKeys,
            currentSongKey = currentSongKey,
            fallbackIndex = fallbackIndex,
        )

        if (listChanged) {
            cancelPendingCommit()
            adapter.notifyDataSetChanged()
        }

        if (scrollState == ViewPager2.SCROLL_STATE_IDLE &&
            !isFingerDown &&
            pendingCommitRunnable == null &&
            activePlayingIndex in songs.indices
        ) {
            snapToIndex(activePlayingIndex)
            scheduleRealignCurrentPage()
        } else {
            updateCounterChip(pager.currentItem.takeIf { it in songs.indices } ?: activePlayingIndex)
        }
    }

    fun onLocalCoverVersionsChanged(versions: Map<String, Long>) {
        if (versions == localCoverVersions) return
        localCoverVersions = versions
        val rv = innerRecyclerView() ?: return
        for (i in 0 until rv.childCount) {
            val holder = rv.getChildViewHolder(rv.getChildAt(i)) as? GalleryViewHolder ?: continue
            val pos = holder.bindingAdapterPosition
            if (pos !in songs.indices) continue
            val song = songs[pos]
            if (song.type == SongType.LOCAL) {
                holder.bind(song, localCoverVersions[song.id] ?: 0L)
            }
        }
    }

    fun release() {
        cancelPendingCommit()
        pager.unregisterOnPageChangeCallback(pageChangeCallback)
        innerRecyclerView()?.let { rv ->
            rv.removeOnLayoutChangeListener(rvLayoutChangeListener)
            rv.removeOnItemTouchListener(rvTouchMonitor)
            rv.setOnTouchListener(null)
            rv.onFlingListener = null
            for (i in 0 until rv.childCount) {
                (rv.getChildViewHolder(rv.getChildAt(i)) as? GalleryViewHolder)?.recycle()
            }
        }
        pager.adapter = null
    }

    private fun innerRecyclerView(): RecyclerView? = pager.getChildAt(0) as? RecyclerView

    private fun resolveDesiredIdleIndex(): Int {
        if (pendingCommitRunnable != null || isFingerDown) {
            return pager.currentItem.takeIf { it in songs.indices } ?: activePlayingIndex
        }
        if (activePlayingIndex in songs.indices) return activePlayingIndex
        return pager.currentItem.takeIf { it in songs.indices } ?: -1
    }

    private fun computeExactScrollPosition(rv: RecyclerView): Float {
        val pageSpan = (rv.width - rv.paddingLeft - rv.paddingRight)
            .takeIf { it > 0 }
            ?: galleryCardSizePx.coerceAtLeast(1)
        val firstChild = rv.getChildAt(0)
        if (firstChild != null) {
            val adapterPos = rv.getChildAdapterPosition(firstChild)
            if (adapterPos != RecyclerView.NO_POSITION) {
                return adapterPos + (rv.paddingLeft - firstChild.left) / pageSpan.toFloat()
            }
        }
        return lastScrolledFloatPos
    }

    private fun handleGalleryFling(rv: RecyclerView, velocityX: Int): Boolean {
        if (!isGalleryActive || hideCenterCard || songs.size <= 1) return false
        val pageSpan = (rv.width - rv.paddingLeft - rv.paddingRight)
            .takeIf { it > 0 }
            ?: galleryCardSizePx
        if (pageSpan <= 0) return false

        val currentExactPos = computeExactScrollPosition(rv)
        // RecyclerView.onFling 的 velocityX 与手势 VelocityTracker.xVelocity 符号相反
        val plan = ClassicCdDeckMath.planHorizontalSnap(
            currentDeckPos = currentExactPos,
            startDeckPos = dragStartFloatPos,
            velocityPxPerSec = -velocityX.toFloat(),
            density = density,
            queueSize = songs.size,
        )
        val clampedTarget = plan.targetIndex.coerceIn(0, songs.lastIndex)
        val dx = ((clampedTarget - currentExactPos) * pageSpan).roundToInt()
        if (dx == 0) return true

        val effectiveSteps = abs(clampedTarget - currentExactPos).roundToInt().coerceAtLeast(1)
        val isFling = plan.isFling && effectiveSteps >= 2
        val durationMs = ClassicCdDeckMath.computeSnapDurationMs(effectiveSteps, isFling).toInt()
        cancelPendingCommit()
        rv.smoothScrollBy(
            dx,
            0,
            if (isFling) flingInterpolator else decelInterpolator,
            durationMs,
        )
        return true
    }

    private fun cancelPendingCommit() {
        pendingCommitRunnable?.let { pager.removeCallbacks(it) }
        pendingCommitRunnable = null
    }

    private fun scheduleCommitAfterDebounce() {
        cancelPendingCommit()
        if (!isGalleryActive || hideCenterCard || isFingerDown || songs.isEmpty()) return
        val targetIndex = pager.currentItem
        if (targetIndex !in songs.indices || targetIndex == activePlayingIndex) return

        val runnable = Runnable {
            pendingCommitRunnable = null
            if (!isGalleryActive ||
                hideCenterCard ||
                isFingerDown ||
                scrollState != ViewPager2.SCROLL_STATE_IDLE
            ) {
                return@Runnable
            }
            val settledIndex = pager.currentItem
            if (settledIndex != targetIndex ||
                settledIndex !in songs.indices ||
                settledIndex == activePlayingIndex
            ) {
                return@Runnable
            }
            if (canSwitchTrack()) {
                activePlayingIndex = settledIndex
                onCommitSong(songs[settledIndex])
            } else {
                onSwitchDenied()
                if (activePlayingIndex in songs.indices) {
                    suppressSettleCommit = true
                    pager.setCurrentItem(activePlayingIndex, true)
                    updateCounterChip(activePlayingIndex)
                }
            }
        }
        pendingCommitRunnable = runnable
        pager.postDelayed(runnable, COMMIT_DEBOUNCE_MS)
    }

    private fun snapToIndex(index: Int) {
        cancelPendingCommit()
        if (index !in songs.indices) {
            lastHapticPosition = -1
            updateCounterChip(-1)
            return
        }
        lastHapticPosition = index
        lastScrolledFloatPos = index.toFloat()
        dragStartFloatPos = index.toFloat()
        if (pager.currentItem != index) {
            suppressSettleCommit = true
            pager.setCurrentItem(index, false)
            pager.post {
                suppressSettleCommit = false
                realignCurrentPage(forceScroll = true)
            }
        }
        updateCounterChip(index)
    }

    private fun scheduleRealignCurrentPage() {
        if (pendingAlignmentPosted) return
        pendingAlignmentPosted = true
        pager.post {
            pendingAlignmentPosted = false
            realignCurrentPage(forceScroll = false)
        }
    }

    /**
     * 当 ViewPager2 内部 RecyclerView 变更了左右 padding（居中留白）或刚完成首次绑定时，
     * 强制让 LinearLayoutManager 将当前页锚定在 paddingLeft 起始位（offset = 0），
     * 避免出现首次进入向屏幕左侧偏移一整个 sidePadding 的错位问题。
     */
    private fun realignCurrentPage(forceScroll: Boolean) {
        if (scrollState != ViewPager2.SCROLL_STATE_IDLE) return
        val rv = innerRecyclerView() ?: return
        val targetIdx = resolveDesiredIdleIndex()
        if (targetIdx !in songs.indices) return
        val lm = rv.layoutManager as? LinearLayoutManager ?: return

        val currentView = lm.findViewByPosition(targetIdx)
        val misaligned = currentView == null || abs(currentView.left - rv.paddingLeft) > 1
        if (forceScroll || misaligned) {
            rv.stopScroll()
            lm.scrollToPositionWithOffset(targetIdx, 0)
        }
        pager.requestTransform()
        syncAttachedChildrenVisuals()
    }

    private fun updateCounterChip(index: Int) {
        counterChip.text = AppleCoverGalleryMath.formatCounterText(index, songs.size)
    }

    private fun syncAttachedChildrenVisuals() {
        val rv = innerRecyclerView() ?: return
        val currentIdx = resolveDesiredIdleIndex().takeIf { it >= 0 } ?: pager.currentItem
        val pageSpan = galleryCardSizePx.coerceAtLeast(1).toFloat()
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            val holder = rv.getChildViewHolder(child) as? GalleryViewHolder
            val pos = if (scrollState == ViewPager2.SCROLL_STATE_IDLE) {
                val adapterPos = holder?.bindingAdapterPosition?.takeIf { it != RecyclerView.NO_POSITION }
                if (adapterPos != null) {
                    (adapterPos - currentIdx).toFloat()
                } else {
                    (child.left - rv.paddingLeft) / pageSpan
                }
            } else {
                holder?.lastTransformPosition ?: ((child.left - rv.paddingLeft) / pageSpan)
            }
            applyVisualsToPage(child, holder, pos)
        }
    }

    private fun applyPageTransform(page: View, position: Float) {
        val rv = innerRecyclerView()
        val holder = rv?.getChildViewHolder(page) as? GalleryViewHolder
        holder?.lastTransformPosition = position
        applyVisualsToPage(page, holder, position)
    }

    private fun applyVisualsToPage(page: View, holder: GalleryViewHolder?, position: Float) {
        val w = page.width.toFloat()
        val h = page.height.toFloat()
        if (w <= 0f || h <= 0f) return

        val isCenterItem = (holder != null && holder.bindingAdapterPosition == pager.currentItem) ||
            abs(position) < 0.05f
        if (hideCenterCard && isCenterItem) {
            holder?.applyMorphCenterState(hideCoverOnly = false, reflectionAlpha = 1f)
            if (page.visibility != View.INVISIBLE) page.visibility = View.INVISIBLE
            return
        }
        if (page.visibility != View.VISIBLE) page.visibility = View.VISIBLE

        if (isCenterItem) {
            holder?.applyMorphCenterState(
                hideCoverOnly = morphActive,
                reflectionAlpha = if (morphActive) morphCenterReflectionAlpha else 1f,
            )
        } else {
            holder?.applyMorphCenterState(hideCoverOnly = false, reflectionAlpha = 1f)
        }

        val t = AppleCoverGalleryMath.computePageTransform(position)
        val isSide = abs(position) >= 0.05f
        val combinedSideReveal = if (morphActive) sideRevealProgress * morphSideReveal else sideRevealProgress
        val extraOutwardTx = if (isSide) {
            sign(position) * (1f - combinedSideReveal) * galleryCardSizePx * SIDE_SLIDE_DISTANCE_FACTOR
        } else {
            0f
        }
        val effectiveAlpha = if (isSide) t.alpha * combinedSideReveal else t.alpha

        page.cameraDistance = AppleCoverGalleryMath.computeCameraDistancePx(w, density)
        page.pivotX = w * 0.5f
        page.pivotY = h * 0.44f
        page.scaleX = t.scale
        page.scaleY = t.scale
        page.rotationY = t.rotationYDeg
        page.translationX = t.translationXFactor * galleryCardSizePx + extraOutwardTx
        page.alpha = effectiveAlpha
        page.translationZ = t.translationZFactor * 32f * density

        holder?.applyDynamicSurface(
            elevationPx = (2f + 14f * t.translationZFactor) * density,
        )
    }

    private inner class GalleryAdapter : RecyclerView.Adapter<GalleryViewHolder>() {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): GalleryViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_apple_cover_gallery, parent, false)
            return GalleryViewHolder(view)
        }

        override fun onBindViewHolder(holder: GalleryViewHolder, position: Int) {
            val song = songs[position]
            holder.lastTransformPosition = (position - pager.currentItem).toFloat()
            holder.applyCardSize(galleryCardSizePx, reflectionHeightPx)
            holder.bind(song, if (song.type == SongType.LOCAL) (localCoverVersions[song.id] ?: 0L) else 0L)
        }

        override fun onViewRecycled(holder: GalleryViewHolder) {
            holder.recycle()
            super.onViewRecycled(holder)
        }

        override fun getItemCount(): Int = songs.size
    }

    private inner class GalleryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val coverCard: MaterialCardView = itemView.findViewById(R.id.galleryCoverCard)
        private val coverImage: ImageView = itemView.findViewById(R.id.galleryCoverImage)
        private val reflectionView: AppleCoverReflectionView = itemView.findViewById(R.id.galleryCoverReflection)

        private var request: Disposable? = null
        private var localCoverJob: Job? = null
        private var boundCacheKey: String? = null
        private var loadGeneration = 0
        var lastTransformPosition: Float = 0f

        init {
            val gestureDetector = GestureDetector(
                itemView.context,
                object : GestureDetector.SimpleOnGestureListener() {
                    override fun onDown(e: MotionEvent): Boolean = true

                    override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                        val pos = bindingAdapterPosition
                        if (pos == RecyclerView.NO_POSITION || !isGalleryActive || hideCenterCard) return false
                        if (pos != pager.currentItem) {
                            pager.setCurrentItem(pos, true)
                            return true
                        }
                        return false
                    }

                    override fun onDoubleTap(e: MotionEvent): Boolean {
                        val pos = bindingAdapterPosition
                        if (pos == RecyclerView.NO_POSITION || !isGalleryActive || hideCenterCard) return false
                        if (pos == pager.currentItem) {
                            onDoubleTapCenter()
                            return true
                        }
                        return false
                    }

                    override fun onLongPress(e: MotionEvent) {
                        val pos = bindingAdapterPosition
                        if (pos == RecyclerView.NO_POSITION || !isGalleryActive || hideCenterCard) return
                        if (pos == pager.currentItem) {
                            coverCard.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            onLongPressCenter()
                        }
                    }
                },
            )
            @SuppressLint("ClickableViewAccessibility")
            coverCard.setOnTouchListener { _, event ->
                gestureDetector.onTouchEvent(event)
            }
        }

        fun applyCardSize(cardSizePx: Int, reflectHeightPx: Int) {
            if (coverCard.layoutParams.width != cardSizePx || coverCard.layoutParams.height != cardSizePx) {
                coverCard.updateLayoutParams {
                    width = cardSizePx
                    height = cardSizePx
                }
            }
            if (reflectionView.layoutParams.width != cardSizePx || reflectionView.layoutParams.height != reflectHeightPx) {
                reflectionView.updateLayoutParams {
                    width = cardSizePx
                    height = reflectHeightPx
                }
            }
        }

        fun applyDynamicSurface(elevationPx: Float) {
            coverCard.cardElevation = elevationPx
        }

        fun applyMorphCenterState(hideCoverOnly: Boolean, reflectionAlpha: Float) {
            val targetVis = if (hideCoverOnly) View.INVISIBLE else View.VISIBLE
            if (coverCard.visibility != targetVis) {
                coverCard.visibility = targetVis
            }
            reflectionView.alpha = reflectionAlpha
        }

        fun createCenterSnapshot(): GalleryCenterSnapshot? {
            if (!coverCard.isAttachedToWindow || coverCard.width <= 0 || coverCard.height <= 0) return null
            return GalleryCenterSnapshot(
                cardView = coverCard,
                cornerRadiusPx = coverCard.radius,
                drawable = coverImage.drawable,
            )
        }

        fun bind(song: SongInfo, localVersion: Long) {
            val songKey = songIdentityKey(song)
            val cacheKey = if (song.type == SongType.LOCAL) "$songKey:v$localVersion" else songKey
            if (cacheKey == boundCacheKey && coverImage.drawable != null) return
            boundCacheKey = cacheKey
            val token = ++loadGeneration
            localCoverJob?.cancel()
            localCoverJob = null
            request?.dispose()
            request = null

            if (song.type == SongType.LOCAL && song.embeddedCoverArt == null) {
                applyFallback(token)
                localCoverJob = scope.launch {
                    val bytes = localMediaCovers.read(song)
                    if (token != loadGeneration) return@launch
                    if (bytes != null && bytes.isNotEmpty()) {
                        loadCandidate(listOf(bytes), 0, token)
                    }
                }
                return
            }

            val candidates = SongCoverUrl.getPlayerCoverCandidates(song)
            if (candidates.isEmpty()) {
                applyFallback(token)
                return
            }
            applyFallback(token)
            loadCandidate(candidates, 0, token)
        }

        fun recycle() {
            loadGeneration++
            localCoverJob?.cancel()
            localCoverJob = null
            request?.dispose()
            request = null
            boundCacheKey = null
            reflectionView.clearReflection()
        }

        private fun loadCandidate(candidates: List<Any>, index: Int, token: Int) {
            if (token != loadGeneration) return
            val targetSize = galleryCardSizePx.coerceIn(256, 768)
            val imageRequest = ImageRequest.Builder(coverImage.context)
                .data(candidates[index])
                .size(targetSize, targetSize)
                .allowHardware(false)
                .target(
                    onSuccess = { drawable ->
                        if (token == loadGeneration) {
                            applyDrawable(drawable)
                        }
                    },
                    onError = {
                        if (token == loadGeneration) {
                            if (index + 1 < candidates.size) {
                                loadCandidate(candidates, index + 1, token)
                            } else {
                                applyFallback(token)
                            }
                        }
                    },
                )
                .build()
            request = coverImage.context.imageLoader.enqueue(imageRequest)
        }

        private fun applyFallback(token: Int) {
            if (token != loadGeneration) return
            val fallback = AppCompatResources.getDrawable(coverImage.context, R.drawable.default_music_cover)
            applyDrawable(fallback)
        }

        private fun applyDrawable(drawable: Drawable?) {
            coverImage.setImageDrawable(drawable)
            reflectionView.setCoverDrawable(drawable)
        }
    }

    companion object {
        private const val GALLERY_VIEWPORT_WIDTH_RATIO = 0.64f
        private const val GALLERY_PORTRAIT_WIDTH_RATIO = 0.78f
        private const val SIDE_SLIDE_DISTANCE_FACTOR = 0.52f
        private const val COMMIT_DEBOUNCE_MS = 150L
        private const val HAPTIC_MIN_INTERVAL_MS = 35L
    }
}
