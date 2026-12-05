package cn.partialy.pm.ui.widget

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.ui.local.LocalAudioGrade

/**
 * 本地音频等级（MP3 / FLAC / Hi-Res / 32bit）与「词」标签公共渲染器，
 * 供通用歌曲列表行与统一多选歌曲行复用，保持 100% 一致的视觉规范。
 */
object PmLocalBadgeBinder {

    fun bindGrade(view: TextView, grade: LocalAudioGrade?) {
        view.isVisible = grade != null
        if (grade != null) {
            bindTag(view, grade.label, grade.color)
        }
    }

    fun bindLyric(view: TextView, hasLyrics: Boolean) {
        view.isVisible = hasLyrics
        if (hasLyrics) {
            bindTag(view, view.context.getString(R.string.local_music_lyric_badge), R.color.pm_local_badge_lyric)
        }
    }

    fun bindTag(view: TextView, text: CharSequence, @ColorRes colorRes: Int) {
        val color = ContextCompat.getColor(view.context, colorRes)
        val density = view.resources.displayMetrics.density
        view.text = text
        view.setTextColor(color)
        view.textSize = 9f
        view.gravity = Gravity.CENTER
        view.includeFontPadding = false
        view.minimumHeight = (16 * density).toInt()
        view.setPadding((3 * density).toInt(), 0, (3 * density).toInt(), 0)
        view.background = GradientDrawable().apply {
            cornerRadius = 3 * density
            setStroke(1, ColorUtils.setAlphaComponent(color, 100))
            setColor(ColorUtils.setAlphaComponent(color, 25))
        }
    }
}
