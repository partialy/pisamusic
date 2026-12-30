package cn.partialy.pm.ui.search

import android.view.View
import android.view.ViewStub
import androidx.fragment.app.Fragment
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.LayoutHostSearchOverlayBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.navigation.PmSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class PlaylistSongSearchSource(
    val adapter: PlaylistDetailContentAdapter,
    val onSongClick: (SongInfo) -> Unit,
    val onPlayAll: () -> Unit,
    val onLoveClick: (SongInfo) -> Unit,
    val onMoreClick: (SongInfo) -> Unit,
)

/** 歌单搜索通过同一 FragmentManager 中的详情页标签恢复数据和操作。 */
abstract class PlaylistSongSearchOwnerFragment : Fragment() {
    private val _playlistSongSearchSource = MutableStateFlow<PlaylistSongSearchSource?>(null)
    internal val playlistSongSearchSource = _playlistSongSearchSource.asStateFlow()
    private var searchOverlay: HostSearchOverlayController? = null

    internal fun bindPlaylistSongSearch(
        activity: BaseActivity,
        detailAdapter: PlaylistDetailContentAdapter,
        overlayStub: ViewStub?,
        underlyingViews: () -> List<View>,
        onSongClick: (SongInfo) -> Unit,
        onPlayAll: () -> Unit,
        onLoveClick: (SongInfo) -> Unit,
        onMoreClick: (SongInfo) -> Unit,
        onOverlayVisibilityChanged: (Boolean) -> Unit,
    ): HostSearchOverlayController? {
        val source = PlaylistSongSearchSource(detailAdapter, onSongClick, onPlayAll, onLoveClick, onMoreClick)
        _playlistSongSearchSource.value = source
        searchOverlay = overlayStub?.let { stub ->
            HostSearchOverlayController(
                activity, LayoutHostSearchOverlayBinding.bind(stub.inflate()), underlyingViews(),
                viewLifecycleOwner, source, onOverlayVisibilityChanged,
            )
        }
        return searchOverlay
    }

    internal fun openPlaylistSongSearch(hint: CharSequence, host: PmSecondaryPageHost?) {
        val ownerTag = tag
        if (host != null && ownerTag != null && (activity as? BaseActivity)?.isEmbeddedPlayerOpen() == false) {
            host.pushSecondaryPage(
                PlaylistSongSearchFragment.newInstance(ownerTag, hint),
                PlaylistSongSearchFragment.ROUTE_TAG,
            )
        } else {
            searchOverlay?.open(hint)
        }
    }

    internal fun hidePlaylistSongSearchKeyboard() {
        searchOverlay?.hideKeyboardIfFocused()
    }

    override fun onDestroyView() {
        searchOverlay?.dispose()
        searchOverlay = null
        _playlistSongSearchSource.value = null
        super.onDestroyView()
    }
}
