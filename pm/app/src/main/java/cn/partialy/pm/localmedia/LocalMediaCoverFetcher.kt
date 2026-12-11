package cn.partialy.pm.localmedia

import cn.partialy.pm.download.DownloadCoverFetcher
import cn.partialy.pm.model.SongInfo
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.network.diagnostic

@Singleton
class LocalMediaCoverFetcher @Inject constructor(
    private val store: LocalMediaCoverStore,
    private val repository: LocalMediaCoverRepository,
) {
    // 图片 CDN 使用独立无认证 client，避免发送业务 Cookie 和签名。
    private val client = OkHttpClient.Builder().diagnostic("local_cover").callTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false).build()

    suspend fun fetchAndSave(target: SongInfo, source: SongInfo, method: LocalMediaMatchMethod,
        signature: String, canCommit: () -> Boolean = { true }, onSaved: () -> Unit = {}): Boolean = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        val bytes = runInterruptible {
            DownloadCoverFetcher.fetch(client, DownloadCoverFetcher.candidates(source), strict = true) { job.ensureActive() }
        } ?: return@withContext false
        job.ensureActive()
        val encoded = store.encode(bytes) ?: return@withContext false
        job.ensureActive()
        if (!canCommit()) return@withContext false
        store.withPublicationLock {
            job.ensureActive()
            if (!canCommit()) return@withPublicationLock false
            val path = store.write(source.type, encoded)
            repository.save(target, source, path, method, signature, canCommit = {
                job.ensureActive()
                canCommit()
            }, onSaved = onSaved)
        }
    }
}
