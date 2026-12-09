package cn.partialy.pm.utils.artist

import android.content.Context
import cn.partialy.pm.model.ArtistKey
import cn.partialy.pm.model.ArtistRef
import cn.partialy.pm.model.FavoriteArtist
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.sync.LibraryAccountScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** 单机收藏，不进入同步 outbox。写入和账号切换使用现有 libraryBoundary。 */
@Singleton
class FavoriteArtistManager @Inject constructor(@ApplicationContext context: Context) {
    private val store = FavoriteArtistStore(context)
    private val account = LibraryAccountScope(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow<List<FavoriteArtist>>(emptyList())
    val favorites: StateFlow<List<FavoriteArtist>> = mutable.asStateFlow()

    init {
        AccountSessionStore.onLibraryAccountChanged {
            mutable.value = emptyList()
            scope.launch { refresh() }
        }
        scope.launch { refresh() }
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        synchronized(AccountSessionStore.libraryBoundary) {
            mutable.value = store.list(account.current())
        }
    }

    fun isFavorited(key: ArtistKey): Boolean = mutable.value.any { it.ref.key == key }

    suspend fun toggle(ref: ArtistRef): Boolean? {
        val generation = AccountSessionStore.libraryGeneration
        return withContext(Dispatchers.IO) {
            synchronized(AccountSessionStore.libraryBoundary) {
                if (generation != AccountSessionStore.libraryGeneration) return@synchronized null
                val id = account.current()
                val added = store.toggle(id, ref)
                mutable.value = store.list(id)
                added
            }
        }
    }

    suspend fun remove(key: ArtistKey): Boolean {
        val generation = AccountSessionStore.libraryGeneration
        return withContext(Dispatchers.IO) {
            synchronized(AccountSessionStore.libraryBoundary) {
                if (generation != AccountSessionStore.libraryGeneration) return@synchronized false
                val id = account.current()
                val removed = store.remove(id, key)
                mutable.value = store.list(id)
                removed
            }
        }
    }
}
