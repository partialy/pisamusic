package cn.partialy.pm.ui.artist

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.artistLookupSource
import cn.partialy.pm.model.supportsArtistProfile
import cn.partialy.pm.network.artist.ArtistResolver
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.personalcloud.isPersonalCloud
import cn.partialy.pm.ui.dialog.ArtistPickerBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.WeakHashMap

object ArtistNavigator {
    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Dependencies { fun artistResolver(): ArtistResolver }

    private val jobs = WeakHashMap<FragmentActivity, Job>()

    fun canOpen(song: SongInfo): Boolean =
        song.type.artistLookupSource.supportsArtistProfile && !song.isPersonalCloud &&
            MusicSourceRuntime.can(song.type, MusicCapability.SEARCH) &&
            MusicSourceRuntime.can(song.type.artistLookupSource, MusicCapability.SEARCH)

    fun openSong(activity: FragmentActivity, song: SongInfo) {
        if (!canOpen(song)) return
        jobs.remove(activity)?.cancel()
        val refs = song.artists.orEmpty().filter { it.key.source == song.type.artistLookupSource }.distinctBy { it.key }
        if (refs.isNotEmpty()) {
            if (refs.size == 1) ArtistProfileActivity.start(activity, refs.first())
            else ArtistPickerBottomSheet.show(activity, "选择歌手", refs) { ArtistProfileActivity.start(activity, it) }
            return
        }
        val resolver = EntryPointAccessors.fromApplication(activity.applicationContext, Dependencies::class.java).artistResolver()
        jobs[activity] = activity.lifecycleScope.launch {
            val loading = PmMessage.loading(activity)
            try {
                val artists = resolver.fromSong(song)
                if (!canOpen(song) || activity.isFinishing || activity.isDestroyed) return@launch
                when (artists.size) {
                    0 -> PmMessage.info(activity, "未找到歌手")
                    1 -> ArtistProfileActivity.start(activity, artists.first())
                    else -> ArtistPickerBottomSheet.show(activity, "选择歌手", artists) { ArtistProfileActivity.start(activity, it) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PmMessage.error(activity, "歌手查询失败")
            } finally { loading.dismiss() }
        }
    }
}
