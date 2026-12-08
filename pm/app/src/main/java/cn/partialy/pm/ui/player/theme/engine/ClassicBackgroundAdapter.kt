package cn.partialy.pm.ui.player.theme.engine

import cn.partialy.pm.ui.player.background.PlayerBackgroundController
import cn.partialy.pm.ui.player.background.PlayerFlowBackgroundConfig
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle

/**
 * 经典背景适配器：
 * - 封装既有 PlayerBackgroundController，支持 cover-flow / cover-blur / black 三种经典底盘
 * - 切换至焕新 Canvas 背景时通过 deactivate() 立即停帧并取消迟到 Coil/模糊/色板回调，杜绝后台画布泄漏
 * - 重新激活时自动重绑最近一次歌曲封面，保证热切零黑屏
 */
internal class ClassicBackgroundAdapter(
    private val controller: PlayerBackgroundController,
) {
    private var active = false
    private var started = false
    private var released = false
    private var activeStyle: ClassicBackgroundStyle = ClassicBackgroundStyle.COVER_FLOW
    private var lastSongKey: String? = null
    private var lastModel: Any? = null
    private var hasBoundSong = false

    fun setFlowConfig(config: PlayerFlowBackgroundConfig) {
        if (released) return
        controller.setConfig(config)
    }

    fun activate(style: ClassicBackgroundStyle) {
        if (released) return
        val wasActive = active
        val prevStyle = activeStyle
        active = true
        activeStyle = style

        when (style) {
            ClassicBackgroundStyle.COVER_FLOW -> controller.setDynamicEnabled(true)
            ClassicBackgroundStyle.COVER_BLUR -> controller.setDynamicEnabled(false)
            ClassicBackgroundStyle.BLACK -> controller.setBlackMode()
        }

        if ((!wasActive || prevStyle == ClassicBackgroundStyle.BLACK) &&
            style != ClassicBackgroundStyle.BLACK &&
            hasBoundSong
        ) {
            controller.bind(lastSongKey ?: "empty", lastModel)
        }
        if (started && style == ClassicBackgroundStyle.COVER_FLOW) {
            controller.onStart()
        } else {
            controller.onStop()
        }
    }

    fun deactivate() {
        if (released) return
        if (!active) return
        active = false
        controller.deactivate()
    }

    fun bind(songKey: String, model: Any?) {
        if (released) return
        lastSongKey = songKey
        lastModel = model
        hasBoundSong = true
        if (active && activeStyle != ClassicBackgroundStyle.BLACK) {
            controller.bind(songKey, model)
        }
    }

    fun onStart() {
        if (released) return
        started = true
        if (active && activeStyle == ClassicBackgroundStyle.COVER_FLOW) {
            controller.onStart()
        }
    }

    fun onStop() {
        started = false
        controller.onStop()
    }

    fun release() {
        if (released) return
        released = true
        active = false
        started = false
        controller.release()
    }
}
