package cn.partialy.pm.ui.discover.nativeui.holders

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.R
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.databinding.ItemDiscoverBannerBinding
import cn.partialy.pm.databinding.ItemDiscoverBannerSlideBinding
import cn.partialy.pm.model.DiscoverBannerItemDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverSemanticPalette
import cn.partialy.pm.ui.home.requestDisallowViewPager2InterceptOnHorizontalDrag
import coil.load

internal class BannerCarouselHolder(
    private val binding: ItemDiscoverBannerBinding,
    private val onBannerClick: (PmActionBinding?) -> Unit,
) : RecyclerView.ViewHolder(binding.root) {

    private val handler = Handler(Looper.getMainLooper())
    private var autoPlayEnabled = false
    private var autoIntervalMs = 4500L
    private var slideCount = 0

    private val autoSlideTask = object : Runnable {
        override fun run() {
            if (autoPlayEnabled && slideCount > 1 && binding.bannerPager.isAttachedToWindow) {
                val next = (binding.bannerPager.currentItem + 1) % slideCount
                binding.bannerPager.setCurrentItem(next, true)
                handler.postDelayed(this, autoIntervalMs)
            }
        }
    }

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            updateDots(position)
            restartAutoPlayIfNeeded()
        }
    }

    init {
        binding.bannerPager.offscreenPageLimit = 1
        (binding.bannerPager.getChildAt(0) as? RecyclerView)?.requestDisallowViewPager2InterceptOnHorizontalDrag()
        binding.bannerPager.registerOnPageChangeCallback(pageChangeCallback)
        binding.root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                restartAutoPlayIfNeeded()
            }

            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacks(autoSlideTask)
            }
        })
    }

    fun bind(item: DiscoverBlockItem.AdminBanner, tabletWideMode: Boolean = false) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val sidePad = if (tabletWideMode) 0 else (16 * density).toInt()
        binding.bannerPager.setPadding(sidePad, 0, sidePad, 0)
        // 平板宽屏调高至 172dp 并将指示点内嵌至卡片内底部，与同排「一起听」卡片像素级齐平。
        val targetH = ((if (tabletWideMode) 172 else 128) * density).toInt()
        val pagerBottomMargin = if (tabletWideMode) 0 else (13 * density).toInt()
        val pagerLp = binding.bannerPager.layoutParams as? ViewGroup.MarginLayoutParams
        if (pagerLp != null && (pagerLp.height != targetH || pagerLp.bottomMargin != pagerBottomMargin)) {
            pagerLp.height = targetH
            pagerLp.bottomMargin = pagerBottomMargin
            binding.bannerPager.layoutParams = pagerLp
        }
        val dotsBottomMargin = if (tabletWideMode) (12 * density).toInt() else 0
        val dotsLp = binding.bannerDotsContainer.layoutParams as? ViewGroup.MarginLayoutParams
        if (dotsLp != null && dotsLp.bottomMargin != dotsBottomMargin) {
            dotsLp.bottomMargin = dotsBottomMargin
            binding.bannerDotsContainer.layoutParams = dotsLp
        }

        val slides = item.banner.items
        slideCount = slides.size
        autoPlayEnabled = item.banner.autoPlay && slides.size > 1
        autoIntervalMs = item.banner.intervalMs.coerceIn(2000, 15000).toLong()
        binding.bannerPager.adapter = SlideAdapter(slides, tabletWideMode, onBannerClick)
        buildDots(slides.size, binding.bannerPager.currentItem.coerceIn(0, (slides.size - 1).coerceAtLeast(0)))
        restartAutoPlayIfNeeded()
    }

    fun unbind() {
        handler.removeCallbacks(autoSlideTask)
    }

    private fun restartAutoPlayIfNeeded() {
        handler.removeCallbacks(autoSlideTask)
        if (autoPlayEnabled && slideCount > 1) {
            handler.postDelayed(autoSlideTask, autoIntervalMs)
        }
    }

    private fun buildDots(count: Int, active: Int) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val container = binding.bannerDotsContainer
        container.removeAllViews()
        container.isVisible = count > 1
        if (count <= 1) return

        for (i in 0 until count) {
            val dot = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    if (i == active) (14 * density).toInt() else (6 * density).toInt(),
                    (5 * density).toInt(),
                ).apply {
                    marginEnd = if (i == count - 1) 0 else (5 * density).toInt()
                }
                background = DiscoverSemanticPalette.pillBackground(
                    if (i == active) {
                        ContextCompat.getColor(ctx, R.color.discover_sky_accent)
                    } else {
                        Color.argb(64, 148, 163, 184)
                    },
                )
            }
            container.addView(dot)
        }
    }

    private fun updateDots(active: Int) {
        val ctx = binding.root.context
        val density = ctx.resources.displayMetrics.density
        val container = binding.bannerDotsContainer
        for (i in 0 until container.childCount) {
            val dot = container.getChildAt(i)
            val lp = dot.layoutParams as LinearLayout.LayoutParams
            lp.width = if (i == active) (14 * density).toInt() else (6 * density).toInt()
            dot.layoutParams = lp
            dot.background = DiscoverSemanticPalette.pillBackground(
                if (i == active) {
                    ContextCompat.getColor(ctx, R.color.discover_sky_accent)
                } else {
                    Color.argb(64, 148, 163, 184)
                },
            )
        }
    }

    private class SlideAdapter(
        private val items: List<DiscoverBannerItemDto>,
        private val tabletWideMode: Boolean,
        private val onClick: (PmActionBinding?) -> Unit,
    ) : RecyclerView.Adapter<SlideAdapter.SlideHolder>() {

        class SlideHolder(val vb: ItemDiscoverBannerSlideBinding) : RecyclerView.ViewHolder(vb.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SlideHolder {
            val vb = ItemDiscoverBannerSlideBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            val density = parent.resources.displayMetrics.density
            val lp = vb.bannerSlideCard.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                val margin = if (tabletWideMode) 0 else (4 * density).toInt()
                lp.marginStart = margin
                lp.marginEnd = margin
                vb.bannerSlideCard.layoutParams = lp
            }
            if (tabletWideMode) {
                vb.bannerTitle.textSize = 18f
                vb.bannerSubtitle.textSize = 12.5f
                val thumbSize = (76 * density).toInt()
                vb.bannerThumb.layoutParams = vb.bannerThumb.layoutParams.apply {
                    width = thumbSize
                    height = thumbSize
                }
            }
            return SlideHolder(vb)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: SlideHolder, position: Int) {
            val slide = items[position]
            val vb = holder.vb
            val ctx = vb.root.context
            val density = ctx.resources.displayMetrics.density
            val toneKey = slide.bgGradient.ifBlank { "sky" }
            val tone = DiscoverSemanticPalette.tone(ctx, toneKey)

            vb.bannerSlideCard.clipToOutline = true
            val isImageMode = slide.bgType == "image" && !slide.bgImageUrl.isNullOrBlank()
            if (isImageMode) {
                vb.bannerSlideCard.background = DiscoverSemanticPalette.cardBackground(ctx, toneKey, 16f)
                vb.bannerBgImage.isVisible = true
                vb.bannerBgScrim.isVisible = true
                vb.bannerBgImage.load(slide.bgImageUrl) { crossfade(true) }
                vb.bannerBgScrim.background = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(
                        ContextCompat.getColor(ctx, R.color.discover_banner_scrim_start),
                        ContextCompat.getColor(ctx, R.color.discover_banner_scrim_mid),
                        ContextCompat.getColor(ctx, R.color.discover_banner_scrim_end),
                    ),
                )
                vb.bannerTitle.setTextColor(Color.WHITE)
                vb.bannerSubtitle.setTextColor(Color.argb(224, 255, 255, 255))
                vb.bannerCapsule.setTextColor(Color.WHITE)
                vb.bannerCapsule.background = DiscoverSemanticPalette.pillBackground(Color.argb(68, 255, 255, 255))
            } else {
                vb.bannerBgImage.isVisible = false
                vb.bannerBgScrim.isVisible = false
                vb.bannerSlideCard.background = DiscoverSemanticPalette.cardBackground(ctx, toneKey, 16f)
                vb.bannerTitle.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_primary))
                vb.bannerSubtitle.setTextColor(ContextCompat.getColor(ctx, R.color.mine_refreshed_text_secondary))
                vb.bannerCapsule.setTextColor(tone.accent)
                vb.bannerCapsule.background = DiscoverSemanticPalette.pillBackground(
                    Color.argb(32, Color.red(tone.accent), Color.green(tone.accent), Color.blue(tone.accent)),
                    tone.stroke,
                    (1f * density).toInt().coerceAtLeast(1),
                )
            }

            vb.bannerCapsule.isVisible = slide.capsule.isNotBlank()
            vb.bannerCapsule.text = slide.capsule
            vb.bannerTitle.text = slide.title
            vb.bannerSubtitle.isVisible = slide.subtitle.isNotBlank()
            vb.bannerSubtitle.text = slide.subtitle

            if (!slide.thumbUrl.isNullOrBlank()) {
                vb.bannerThumb.isVisible = true
                vb.bannerThumb.clipToOutline = true
                vb.bannerThumb.background = DiscoverSemanticPalette.pillBackground(Color.TRANSPARENT).apply {
                    cornerRadius = 12f * density
                }
                vb.bannerThumb.load(slide.thumbUrl) { crossfade(true) }
            } else {
                vb.bannerThumb.isVisible = false
            }

            vb.root.setOnClickListener { onClick(slide.action) }
        }
    }
}
