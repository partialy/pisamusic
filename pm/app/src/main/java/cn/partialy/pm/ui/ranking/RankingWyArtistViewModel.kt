package cn.partialy.pm.ui.ranking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.model.ranking.RankingArtistItem
import cn.partialy.pm.network.ranking.RankingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 网易云音乐歌手榜独立页状态管理：支持 4 个地区（1=华语、2=欧美、3=韩国、4=日本）切换与缓存。
 */
@HiltViewModel
class RankingWyArtistViewModel @Inject constructor(
    private val rankingRepository: RankingRepository,
) : ViewModel() {

    private val _areaType = MutableStateFlow(AREA_ZH)
    val areaType: StateFlow<Int> = _areaType.asStateFlow()

    private val _artists = MutableStateFlow<List<RankingArtistItem>>(emptyList())
    val artists: StateFlow<List<RankingArtistItem>> = _artists.asStateFlow()

    private val _updateText = MutableStateFlow("")
    val updateText: StateFlow<String> = _updateText.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _loadError = MutableStateFlow<Throwable?>(null)
    val loadError: StateFlow<Throwable?> = _loadError.asStateFlow()

    /** 切换地区或重试成功时递增，驱动顶部 CoverFlow 重置到第 1 位歌手。 */
    private val _bannerResetToken = MutableStateFlow(0)
    val bannerResetToken: StateFlow<Int> = _bannerResetToken.asStateFlow()

    private val areaCache = mutableMapOf<Int, List<RankingArtistItem>>()
    private var loadJob: Job? = null
    private var initialized = false

    fun init(initialUpdateText: String) {
        if (initialized) return
        initialized = true
        _updateText.value = initialUpdateText
        loadArea(_areaType.value, forceRefresh = false, isRefreshGesture = false)
    }

    fun selectArea(type: Int) {
        val target = type.coerceIn(AREA_ZH, AREA_JA)
        if (_areaType.value == target && _artists.value.isNotEmpty()) return
        _areaType.value = target
        _loadError.value = null
        val cached = areaCache[target]
        if (cached != null && cached.isNotEmpty()) {
            loadJob?.cancel()
            _isLoading.value = false
            _isRefreshing.value = false
            _artists.value = cached
            _bannerResetToken.value += 1
            return
        }
        _artists.value = emptyList()
        _bannerResetToken.value += 1
        loadArea(target, forceRefresh = false, isRefreshGesture = false)
    }

    fun refresh() {
        val current = _areaType.value
        _bannerResetToken.value += 1
        loadArea(current, forceRefresh = true, isRefreshGesture = true)
    }

    fun retry() {
        val current = _areaType.value
        _bannerResetToken.value += 1
        loadArea(current, forceRefresh = true, isRefreshGesture = false)
    }

    private fun loadArea(
        type: Int,
        forceRefresh: Boolean,
        isRefreshGesture: Boolean,
    ) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (isRefreshGesture) {
                _isRefreshing.value = true
            } else {
                _isLoading.value = true
            }
            _loadError.value = null
            try {
                val list = rankingRepository.loadWyArtists(type = type, forceRefresh = forceRefresh)
                areaCache[type] = list
                if (_areaType.value == type) {
                    _artists.value = list
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (_areaType.value == type) {
                    _loadError.value = t
                }
            } finally {
                if (isRefreshGesture) {
                    _isRefreshing.value = false
                } else {
                    _isLoading.value = false
                }
            }
        }
    }

    companion object {
        const val AREA_ZH = 1
        const val AREA_EU = 2
        const val AREA_KO = 3
        const val AREA_JA = 4
    }
}
