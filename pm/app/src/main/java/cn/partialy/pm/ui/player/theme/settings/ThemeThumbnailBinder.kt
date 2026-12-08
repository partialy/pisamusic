package cn.partialy.pm.ui.player.theme.settings

import android.graphics.drawable.Drawable
import android.widget.ImageView
import coil.dispose
import coil.load
import java.util.WeakHashMap

/** 静态截图优先，失败按候选回退；列表复用时旧请求不得覆盖新卡片。 */
internal object ThemeThumbnailBinder {
    private val bindings = WeakHashMap<ImageView, Any>()

    fun bind(view: ImageView, candidates: List<Any>, fallback: Drawable) {
        clear(view)
        val token = Any()
        bindings[view] = token
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        view.setImageDrawable(fallback)
        fun load(index: Int) {
            if (bindings[view] !== token || index >= candidates.size) return
            view.load(candidates[index]) {
                placeholder(fallback)
                error(fallback)
                listener(onError = { _, _ ->
                    view.post { load(index + 1) }
                })
            }
        }
        load(0)
    }

    fun clear(view: ImageView) {
        bindings.remove(view)
        view.dispose()
    }
}
