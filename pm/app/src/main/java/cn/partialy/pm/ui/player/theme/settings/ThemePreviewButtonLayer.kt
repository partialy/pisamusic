package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.view.View
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.ThemeButtonsSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonGroup
import cn.partialy.pm.ui.player.theme.widget.PlayerButtonStylePolicy
import cn.partialy.pm.ui.player.theme.widget.ThemePlayerButton
import coil.ImageLoader
import coil.decode.SvgDecoder
import coil.request.Disposable
import coil.request.ImageRequest
import java.io.File
import kotlin.math.roundToInt

/** 复用真实播放器按钮绘制；预览不持有 ActivityPlayerBinding 或真实播放状态。 */
internal class ThemePreviewButtonLayer(
    private val context: Context,
    private val invalidate: () -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private data class Entry(val slot: String, val group: PlayerButtonGroup, val res: Int, val x: Float)
    private val entries = listOf(
        Entry(ThemeIds.SLOT_COLLAPSE, PlayerButtonGroup.HEADER, R.drawable.ic_chevron_down_24, .10f),
        Entry(ThemeIds.SLOT_SHARE, PlayerButtonGroup.HEADER, R.drawable.ic_share_24, .90f),
        Entry(ThemeIds.SLOT_LOVE, PlayerButtonGroup.ACTION, R.drawable.ic_love_24, .10f),
        Entry(ThemeIds.SLOT_EQ, PlayerButtonGroup.ACTION, R.drawable.ic_equalizer_24, .26f),
        Entry(ThemeIds.SLOT_QUALITY, PlayerButtonGroup.ACTION, R.drawable.ic_audio_quality_24, .42f),
        Entry(ThemeIds.SLOT_COMMENT, PlayerButtonGroup.ACTION, R.drawable.ic_sider_feedback_24, .58f),
        Entry(ThemeIds.SLOT_LISTEN_TOGETHER, PlayerButtonGroup.ACTION, R.drawable.ic_listen_together_24, .74f),
        Entry(ThemeIds.SLOT_MORE, PlayerButtonGroup.ACTION, R.drawable.ic_more_vert_24, .90f),
        Entry(ThemeIds.SLOT_REPEAT, PlayerButtonGroup.CONTROL, R.drawable.ic_repeat_24, .14f),
        Entry(ThemeIds.SLOT_PREV, PlayerButtonGroup.CONTROL, R.drawable.ic_prev_new_24, .32f),
        Entry(ThemeIds.SLOT_PLAY, PlayerButtonGroup.CONTROL, R.drawable.ic_play_24, .50f),
        Entry(ThemeIds.SLOT_NEXT, PlayerButtonGroup.CONTROL, R.drawable.ic_next_new_24, .68f),
        Entry(ThemeIds.SLOT_QUEUE, PlayerButtonGroup.CONTROL, R.drawable.ic_play_queue_24, .86f),
    )
    private val views = entries.map { ThemePlayerButton(context).apply {
        background = null
        scaleType = ImageView.ScaleType.FIT_CENTER
        val side = (60 * density).roundToInt()
        val pad = (18 * density).roundToInt()
        setPadding(pad, pad, pad, pad)
        measure(View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(side, View.MeasureSpec.EXACTLY))
        layout(0, 0, side, side)
    } }
    private val loader = ImageLoader.Builder(context.applicationContext).okHttpClient(cn.partialy.pm.logging.network.imageDiagnosticClient).components { add(SvgDecoder.Factory()) }.build()
    private val disposables = mutableListOf<Disposable>()
    private val loaded = mutableMapOf<String, Drawable>()
    private var spec = ThemeButtonsSpec()
    private var root: String? = null
    private var generation = 0
    private var playing = true
    private var loved = false
    private var initialized = false

    fun bind(next: ThemeButtonsSpec, assetRoot: String?) {
        val iconsChanged = !initialized || spec.iconPack != next.iconPack || spec.iconAssets != next.iconAssets || root != assetRoot
        spec = next
        root = assetRoot
        initialized = true
        val tint = PlayerButtonStylePolicy.parseColorOrDefault(next.shellTint, Color.WHITE)
        entries.forEachIndexed { i, entry ->
            val primary = entry.slot == ThemeIds.SLOT_PLAY
            val shell = if (PlayerButtonStylePolicy.shouldApplyShell(next.shellStyle, next.shellScope, entry.group)) next.shellStyle else ButtonShellStyle.NONE
            views[i].configureShell(shell, tint, PlayerButtonStylePolicy.shellDiameterDpFor(entry.group, primary), primary, i+1)
            if (primary && shell == ButtonShellStyle.NONE) views[i].setBackgroundResource(R.drawable.bg_play_pause_circle)
            else views[i].background = null
        }
        if (iconsChanged) loadIcons()
        applyIcons()
    }

    private fun loadIcons() {
        val token = ++generation
        disposables.forEach { it.dispose() }
        disposables.clear()
        loaded.clear()
        val (assetRoot, slots) = PlayerButtonStylePolicy.resolveIconSlotMap(spec, root)
        if (assetRoot.isNullOrBlank()) return
        slots.forEach { (slot, path) ->
            val rel = path.trim().trimStart('/')
            if (rel.isEmpty() || rel.contains("..")) return@forEach
            val dir = File(assetRoot)
            val source = if (dir.isAbsolute && dir.isDirectory) File(dir, rel) else "file:///android_asset/" + assetRoot.trim('/') + "/" + rel
            val request = ImageRequest.Builder(context).data(source).size((24*density).roundToInt()).allowHardware(false)
                .target(onSuccess = { drawable ->
                    if (token == generation) { loaded[slot] = drawable.mutate(); applyIcons(); invalidate() }
                }).build()
            disposables += loader.enqueue(request)
        }
    }

    private fun applyIcons() {
        val normal = PlayerButtonStylePolicy.parseColorOrDefault(spec.iconTint, Color.WHITE)
        entries.forEachIndexed { i, entry ->
            val slot = when {
                entry.slot == ThemeIds.SLOT_PLAY && playing -> ThemeIds.SLOT_PAUSE
                entry.slot == ThemeIds.SLOT_LOVE && loved -> ThemeIds.SLOT_LOVE_ACTIVE
                else -> entry.slot
            }
            val view = views[i]
            val custom = loaded[slot]
            if (custom != null) view.setImageDrawable(custom)
            else view.setImageResource(when (slot) {
                ThemeIds.SLOT_PAUSE -> R.drawable.ic_pause_24
                ThemeIds.SLOT_LOVE_ACTIVE -> R.drawable.ic_love_fill_24
                else -> entry.res
            })
            view.imageTintList = ColorStateList.valueOf(if (slot == ThemeIds.SLOT_LOVE_ACTIVE) ContextCompat.getColor(context, R.color.red) else normal)
        }
    }

    fun setPlaying(value: Boolean) {
        if (playing != value) { playing = value; applyIcons(); invalidate() }
    }

    private fun groupY(group: PlayerButtonGroup, compact: Boolean): Float = when (group) {
        PlayerButtonGroup.HEADER -> .075f
        PlayerButtonGroup.ACTION -> if (compact) .72f else .59f
        PlayerButtonGroup.CONTROL -> if (compact) .91f else .79f
    }

    private fun factor(w: Float) = w / (380f * density)
    fun draw(canvas: Canvas, w: Float, h: Float, compact: Boolean) {
        entries.forEachIndexed { i, e ->
            val v = views[i]
            val scale = factor(w)
            canvas.save()
            canvas.translate(w*e.x, h*groupY(e.group, compact))
            canvas.scale(scale, scale)
            canvas.translate(-v.width*.5f, -v.height*.5f)
            v.draw(canvas)
            canvas.restore()
        }
    }

    fun tap(x: Float, y: Float, w: Float, h: Float, compact: Boolean): String? {
        val index = entries.indexOfFirst { e ->
            kotlin.math.abs(x-w*e.x) <= w*.075f && kotlin.math.abs(y-h*groupY(e.group, compact)) <= w*.075f
        }
        if (index < 0) return null
        val entry = entries[index]
        views[index].shatterOnTap()
        if (entry.slot == ThemeIds.SLOT_LOVE) { loved = !loved; applyIcons() }
        invalidate()
        return entry.slot
    }

    fun release() {
        generation++
        disposables.forEach { it.dispose() }
        disposables.clear()
        loaded.clear()
        loader.shutdown()
    }
}
