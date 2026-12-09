package cn.partialy.pm.ui.artist

import cn.partialy.pm.model.ArtistPage
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueOriginMetadata
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 仅补全逻辑歌曲元数据，不预取 URL。生命周期取消及队列版本同时守卫。 */
internal class ArtistQueueCoordinator(
    private val scope: CoroutineScope,
    private val music: MusicController,
    private val roomActive: () -> Boolean,
    private val onMessage: (String) -> Unit,
) {
    private var job: Job? = null
    private var generation = 0L

    fun cancel() { generation++; job?.cancel(); job = null }

    fun play(source: SongType, queueId: String, title: String, loaded: List<SongInfo>,
             nextKey: String?, initialized: Boolean, selected: SongInfo? = null,
             fetch: suspend (String?) -> ArtistPage<SongInfo>) {
        cancel()
        if (roomActive()) { onMessage("一起听期间请通过房间队列操作"); return }
        val token = generation
        val account = AccountSessionStore.libraryGeneration
        val valid = {
            token == generation && account == AccountSessionStore.libraryGeneration && !roomActive() &&
                MusicSourceRuntime.can(source, MusicCapability.PLAY)
        }
        if (!valid()) { onMessage("当前音源不可播放"); return }
        job = scope.launch {
            try {
                var cursor = nextKey
                val first = if (initialized) loaded else fetch(null).let { cursor = it.nextKey; it.items }
                val songs = first.filter(SongInfo::availableForPlayback).distinctBy { it.type to it.id }
                if (songs.isEmpty()) { if (valid()) onMessage("没有可播放的歌曲"); return@launch }
                val index = selected?.let { target -> songs.indexOfFirst { it.type == target.type && it.id == target.id } } ?: 0
                if (index < 0) { if (valid()) onMessage("当前歌曲不可播放"); return@launch }
                val id = "$queueId:${java.util.UUID.randomUUID()}"
                var revision = music.replaceArtistQueue(songs, index, QueueOriginMetadata(id, title), valid)
                    ?: return@launch
                val seen = songs.mapTo(HashSet()) { it.type to it.id }
                val cursors = HashSet<String>()
                while (valid() && music.isPlayListSource(id) && music.queueRevision == revision) {
                    val current = cursor ?: break
                    if (!cursors.add(current)) break
                    val page = fetch(current)
                    if (!valid() || music.queueRevision != revision || !music.isPlayListSource(id)) break
                    val additions = page.items.filter(SongInfo::availableForPlayback).filter { seen.add(it.type to it.id) }
                    if (additions.isEmpty()) break
                    revision = music.appendArtistQueue(additions, id, revision, valid) ?: break
                    cursor = page.nextKey.takeIf { page.hasMore && it != current }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (valid()) onMessage("部分歌曲加载失败") }
        }
    }
}
