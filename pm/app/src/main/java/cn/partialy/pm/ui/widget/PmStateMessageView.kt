package cn.partialy.pm.ui.widget

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.res.use
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import cn.partialy.pm.R

/** 列表或内容区占位。文案独立于动效，可直接由页面更新。 */
class PmStateMessageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    private val illustration = PmStateIllustrationView(context)
    private val message = AppCompatTextView(context).apply {
        gravity = Gravity.CENTER
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        TextViewCompat.setTextAppearance(this, com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
        setTextColor(context.getColor(R.color.text_secondary))
    }

    var stateKind: PmStateKind
        get() = illustration.stateKind
        set(value) { illustration.stateKind = value }

    var showIllustration: Boolean
        get() = illustration.isVisible
        set(value) { illustration.isVisible = value }

    var text: CharSequence?
        get() = message.text
        set(value) { message.text = value }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        context.obtainStyledAttributes(attrs, R.styleable.PmStateMessageView).use {
            stateKind = PmStateKind.entries[it.getInt(R.styleable.PmStateMessageView_pmStateKind, 0)]
            val size = it.getDimensionPixelSize(
                R.styleable.PmStateMessageView_pmStateIllustrationSize,
                resources.getDimensionPixelSize(R.dimen.pm_state_illustration_size),
            )
            addView(illustration, LayoutParams(size, size))
            addView(message, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            text = it.getText(R.styleable.PmStateMessageView_android_text)
        }
    }

    fun setText(@StringRes textRes: Int) {
        text = context.getText(textRes)
    }
}
