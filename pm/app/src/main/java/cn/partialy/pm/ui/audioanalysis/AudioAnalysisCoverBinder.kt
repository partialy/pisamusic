package cn.partialy.pm.ui.audioanalysis

import android.widget.ImageView
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.local.LocalCoverViewBinding
import cn.partialy.pm.ui.player.SongCoverRequestBinder
import coil.dispose

/** Reuse both existing cover paths; never let a previous song's request overwrite the header. */
internal class AudioAnalysisCoverBinder(private val view: ImageView) {
    private val remote = SongCoverRequestBinder(view) {}
    private var songKey: Pair<SongType, String>? = null
    private var released = false

    fun bind(song: SongInfo?) {
        if (released) return
        val key = song?.let { it.type to it.id }
        if (song?.type == SongType.LOCAL) {
            if (key != songKey) {
                remote.bind(null, false)
                view.dispose()
                LocalCoverViewBinding.bind(view, song.id)
            }
        } else {
            LocalCoverViewBinding.clear(view)
            view.dispose()
            if (key != songKey) view.setImageResource(R.drawable.default_music_cover)
            remote.bind(song, false)
        }
        songKey = key
    }

    fun dispose() {
        if (released) return
        released = true
        LocalCoverViewBinding.clear(view)
        view.dispose()
        remote.dispose()
    }
}
