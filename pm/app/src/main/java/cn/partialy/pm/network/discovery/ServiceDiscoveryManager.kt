package cn.partialy.pm.network.discovery

import android.content.Context
import android.util.Log
import cn.partialy.pm.BuildConfig
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.network.diagnostic
import cn.partialy.pm.logging.trace.withDiagnosticTrace
import okhttp3.Request
import okhttp3.Response

/**
 * 串行刷新服务发现文档，并原子发布“文档 + 已选 origin”。
 * 系统请求拦截器读取当前 origin，ConfigManager 使用返回快照绑定对应 bootstrap。
 */
class ServiceDiscoveryManager(
    private val embeddedBaseUrl: String,
    discoveryDocumentUrl: String = DEFAULT_DISCOVERY_DOCUMENT_URL,
    private val cache: ServiceDiscoveryCache,
    private val fetchDocument: suspend (String) -> String?,
    private val healthCheck: suspend (String) -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isDevMode: Boolean = BuildConfig.DEBUG,
) {
    constructor(
        context: Context,
        embeddedBaseUrl: String,
        discoveryDocumentUrl: String = DEFAULT_DISCOVERY_DOCUMENT_URL,
        isDevMode: Boolean = BuildConfig.DEBUG,
    ) : this(
        embeddedBaseUrl = embeddedBaseUrl,
        discoveryDocumentUrl = discoveryDocumentUrl,
        cache = ServiceDiscoveryPrefs(context),
        fetchDocument = { url -> DiscoveryNetwork.fetchDocument(url) },
        healthCheck = { url -> DiscoveryNetwork.checkHealth(url) },
        isDevMode = isDevMode,
    )

    private val embeddedDocument = createEmbeddedDocument(embeddedBaseUrl)
    private val discoveryDocumentUrl = validateDiscoveryDocumentUrl(discoveryDocumentUrl)
    private val refreshMutex = Mutex()
    private val current = AtomicReference(
        ResolvedDiscovery(
            snapshot = ServiceDiscoverySnapshot(ServiceDiscoverySource.EMBEDDED, embeddedDocument),
            origin = ServiceDiscoveryRules.orderedOrigins(embeddedDocument).first(),
        ),
    )

    fun currentSnapshot(): ServiceDiscoverySnapshot = current.get().snapshot

    /** 使用引用身份判断调用方持有的快照是否仍是当前原子快照。 */
    fun isCurrent(snapshot: ServiceDiscoverySnapshot): Boolean = current.get().snapshot === snapshot

    /** 与 discovery 刷新共用同一把锁，避免 current 校验与配置发布之间被新快照插入。 */
    suspend fun publishIfCurrent(
        snapshot: ServiceDiscoverySnapshot,
        publish: () -> Unit,
    ): Boolean = refreshMutex.withLock {
        if (current.get().snapshot !== snapshot) return@withLock false
        publish()
        true
    }

    fun resolveApiUrl(path: String): String = resolveAgainstOrigin(current.get().origin.apiBaseUrl, path)

    fun resolveAssetUrl(path: String): String =
        resolveAgainstOrigin(current.get().origin.apiBaseUrl, path, allowQuery = true)

    fun currentRealtimeBaseUrl(): String = current.get().origin.realtimeBaseUrl

    /**
     * 非阻塞同步预热：仅在进程刚恢复、尚无并发刷新锁竞争时，快速激活本地缓存或内置首节点。
     */
    fun prepareCachedOriginSync(): ServiceDiscoverySnapshot? {
        if (!refreshMutex.tryLock()) return null
        try {
            if (isDevMode) {
                val selectedSnapshot = ServiceDiscoverySnapshot(ServiceDiscoverySource.EMBEDDED, embeddedDocument)
                val origin = ServiceDiscoveryRules.orderedOrigins(selectedSnapshot.document).first()
                current.set(ResolvedDiscovery(snapshot = selectedSnapshot, origin = origin))
                return selectedSnapshot
            }
            val previous = current.get()
            if (previous.snapshot.source != ServiceDiscoverySource.EMBEDDED) {
                return previous.snapshot
            }
            val currentVersion = previous.snapshot.document.configVersion
            val cached = runCatching { cache.read() }.getOrNull() ?: return null
            val cachedDocument = ServiceDiscoveryRules.parseAndValidate(cached.rawJson)
                ?.takeIf { it.configVersion == cached.configVersion }
                ?: return null
            if (cachedDocument.configVersion < currentVersion) return null

            val selectedSnapshot = ServiceDiscoverySnapshot(ServiceDiscoverySource.CACHE, cachedDocument)
            val origin = ServiceDiscoveryRules.orderedOrigins(cachedDocument).first()
            current.set(ResolvedDiscovery(snapshot = selectedSnapshot, origin = origin))
            return selectedSnapshot
        } finally {
            refreshMutex.unlock()
        }
    }

    /**
     * SWR 启动缓存优先：
     * - Debug 模式直接激活内置开发地址（0 网络阻塞）；
     * - Release 模式若本地缓存有效且版本不低于当前内置版本，立即发布缓存首节点并跳过同步探活；
     * - 无可用缓存时返回 null，由调用方触发同步 [refresh]。
     */
    suspend fun prepareCachedOriginForStartup(): ServiceDiscoverySnapshot? = refreshMutex.withLock {
        if (isDevMode) {
            val selectedSnapshot = ServiceDiscoverySnapshot(ServiceDiscoverySource.EMBEDDED, embeddedDocument)
            val origin = ServiceDiscoveryRules.orderedOrigins(selectedSnapshot.document).first()
            current.set(ResolvedDiscovery(snapshot = selectedSnapshot, origin = origin))
            return@withLock selectedSnapshot
        }

        val previous = current.get()
        val currentVersion = previous.snapshot.document.configVersion
        val cachedDocument = readValidatedCache() ?: return@withLock null
        if (cachedDocument.configVersion < currentVersion) return@withLock null

        val selectedSnapshot = ServiceDiscoverySnapshot(ServiceDiscoverySource.CACHE, cachedDocument)
        val origin = ServiceDiscoveryRules.orderedOrigins(cachedDocument).first()
        current.set(ResolvedDiscovery(snapshot = selectedSnapshot, origin = origin))
        if (BuildConfig.DEBUG) {
            runCatching {
                Log.d(TAG, "SWR 启动命中缓存服务发现 v${cachedDocument.configVersion} -> ${origin.apiBaseUrl}")
            }
        }
        selectedSnapshot
    }

    suspend fun refresh(): ServiceDiscoverySnapshot = refreshMutex.withLock {
        if (isDevMode) {
            if (BuildConfig.DEBUG) {
                runCatching {
                    Log.d(TAG, "Dev/Debug 模式：跳过远程服务发现，直接使用开发配置服务地址: $embeddedBaseUrl")
                }
            }
            val selectedSnapshot = ServiceDiscoverySnapshot(ServiceDiscoverySource.EMBEDDED, embeddedDocument)
            val selectedOrigin = selectHealthyOrigin(selectedSnapshot.document)
            val next = ResolvedDiscovery(snapshot = selectedSnapshot, origin = selectedOrigin)
            current.set(next)
            return@withLock next.snapshot
        }

        val previous = current.get()
        val currentVersion = previous.snapshot.document.configVersion
        val remoteRaw = fallbackOnFailure {
            withContext(ioDispatcher) { fetchDocument(discoveryDocumentUrl) }
        }
        if (BuildConfig.DEBUG) {
            runCatching {
                if (remoteRaw != null) {
                    Log.d(TAG, "从 $discoveryDocumentUrl 拉取到配置 JSON:\n$remoteRaw")
                } else {
                    Log.w(TAG, "从 $discoveryDocumentUrl 拉取配置失败或结果为空")
                }
            }
        }
        val remoteDocument = remoteRaw?.let(ServiceDiscoveryRules::parseAndValidate)
        val cachedDocument = readValidatedCache()

        if (remoteRaw != null && remoteDocument != null && remoteDocument.configVersion >= currentVersion) {
            fallbackOnFailure {
                withContext(ioDispatcher) {
                    cache.saveIfNotOlder(remoteRaw, remoteDocument.configVersion)
                }
            }
        }

        val selectedDocument = ServiceDiscoveryRules.chooseDocument(
            remote = remoteDocument,
            cached = cachedDocument,
            currentVersion = currentVersion,
        )
        val selectedSnapshot = when {
            selectedDocument != null && selectedDocument === remoteDocument -> {
                ServiceDiscoverySnapshot(ServiceDiscoverySource.REMOTE, selectedDocument)
            }
            selectedDocument != null && selectedDocument === cachedDocument -> {
                ServiceDiscoverySnapshot(ServiceDiscoverySource.CACHE, selectedDocument)
            }
            embeddedDocument.configVersion >= currentVersion -> {
                ServiceDiscoverySnapshot(ServiceDiscoverySource.EMBEDDED, embeddedDocument)
            }
            else -> previous.snapshot
        }
        val selectedOrigin = selectHealthyOrigin(selectedSnapshot.document)
        val next = ResolvedDiscovery(snapshot = selectedSnapshot, origin = selectedOrigin)
        current.set(next)
        next.snapshot
    }

    private suspend fun readValidatedCache(): DiscoveryDocumentV1? {
        val cached = fallbackOnFailure {
            withContext(ioDispatcher) { cache.read() }
        } ?: return null
        val parsed = ServiceDiscoveryRules.parseAndValidate(cached.rawJson) ?: return null
        return parsed.takeIf { it.configVersion == cached.configVersion }
    }

    private suspend fun selectHealthyOrigin(document: DiscoveryDocumentV1): DiscoveryServiceOrigin {
        val origins = ServiceDiscoveryRules.orderedOrigins(document)
        val first = origins.first()
        for (origin in origins) {
            val healthUrl = resolveAgainstOrigin(origin.apiBaseUrl, document.desktop.healthCheckPath)
            var healthException: Throwable? = null
            val healthy = try {
                withContext(ioDispatcher) { healthCheck(healthUrl) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                healthException = t
                false
            }
            if (BuildConfig.DEBUG) {
                runCatching {
                    if (healthy) {
                        Log.d(TAG, "节点健康探测: $healthUrl -> healthy=true")
                    } else {
                        val reason = if (healthException != null) {
                            " (${healthException.javaClass.simpleName}: ${healthException.message})"
                        } else {
                            " (响应非 2xx 状态码)"
                        }
                        Log.w(TAG, "节点健康探测: $healthUrl -> healthy=false$reason")
                    }
                }
            }
            if (healthy) {
                if (BuildConfig.DEBUG) {
                    runCatching {
                        Log.d(TAG, "选定可用服务 Origin: ${origin.id} (${origin.apiBaseUrl})")
                    }
                }
                return origin
            }
        }
        if (BuildConfig.DEBUG) {
            runCatching {
                Log.w(TAG, "所有候选节点健康探测均未通过，回退首选节点: ${first.id} (${first.apiBaseUrl})")
            }
        }
        return first
    }

    /** 普通 I/O 故障允许降级；协程取消必须原样向上传播。 */
    private suspend fun <T> fallbackOnFailure(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    private data class ResolvedDiscovery(
        val snapshot: ServiceDiscoverySnapshot,
        val origin: DiscoveryServiceOrigin,
    )

    companion object {
        const val DEFAULT_DISCOVERY_DOCUMENT_URL = "https://pisamusic.partialy.cn/pm-config/config-v1.json"

        private fun validateDiscoveryDocumentUrl(rawUrl: String): String {
            val url = requireNotNull(rawUrl.toHttpUrlOrNull()) { "非法服务发现文档地址" }
            require(
                url.isHttps &&
                    url.username.isEmpty() &&
                    url.password.isEmpty() &&
                    url.query == null &&
                    url.fragment == null,
            ) { "服务发现文档地址必须为无认证信息、query、fragment 的 HTTPS URL" }
            return url.toString()
        }

        private fun createEmbeddedDocument(rawBaseUrl: String): DiscoveryDocumentV1 {
            val baseUrl = requireNotNull(rawBaseUrl.toHttpUrlOrNull()) { "非法 embedded 服务地址" }
            require(baseUrl.scheme == "http" || baseUrl.scheme == "https") { "embedded 服务地址仅支持 HTTP(S)" }
            require(
                baseUrl.username.isEmpty() &&
                    baseUrl.password.isEmpty() &&
                    baseUrl.encodedPath == "/" &&
                    baseUrl.query == null &&
                    baseUrl.fragment == null,
            ) { "embedded 服务地址必须为纯 origin" }
            val origin = baseUrl.toString().removeSuffix("/")
            return DiscoveryDocumentV1(
                schemaVersion = 1,
                configVersion = EMBEDDED_CONFIG_VERSION,
                publishedAt = "1970-01-01T00:00:00Z",
                desktop = DiscoveryServiceBlock(
                    minimumSupportedVersion = "0.0.0",
                    healthCheckPath = "/api/health",
                    bootstrapPath = "/api/config/bootstrap",
                    serviceOrigins = listOf(
                        DiscoveryServiceOrigin(
                            id = "embedded",
                            priority = 0,
                            apiBaseUrl = origin,
                            realtimeBaseUrl = origin,
                        ),
                    ),
                    updateFeedBaseUrls = emptyList(),
                ),
            )
        }

        private fun resolveAgainstOrigin(rawOrigin: String, path: String, allowQuery: Boolean = false): String {
            require(
                path.startsWith('/') &&
                    !path.startsWith("//") &&
                    '\\' !in path &&
                    (allowQuery || '?' !in path) &&
                    '#' !in path,
            ) { "服务路径必须是根相对路径: $path" }
            val origin = requireNotNull(rawOrigin.toHttpUrlOrNull()) { "非法服务 origin" }
            val resolved = requireNotNull(origin.resolve(path))
            require(sameOrigin(origin, resolved)) { "服务路径不得覆盖已选 origin: $path" }
            return resolved.toString()
        }

        private fun sameOrigin(left: HttpUrl, right: HttpUrl): Boolean =
            left.scheme == right.scheme && left.host == right.host && left.port == right.port

        private const val TAG = "ServiceDiscovery"
        private const val EMBEDDED_CONFIG_VERSION = 1
    }
}

private object DiscoveryNetwork {
    private const val HEALTH_TIMEOUT_SECONDS = 6L

    private val documentClient = OkHttpClient.Builder().diagnostic("discovery_document")
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(5, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()
    private val healthClient = OkHttpClient.Builder().diagnostic("discovery_health")
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(HEALTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(HEALTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(HEALTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(HEALTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    suspend fun fetchDocument(url: String): String? {
        val request = Request.Builder()
            .url(url)
            .get()
            .cacheControl(CacheControl.FORCE_NETWORK)
            .header("Cache-Control", "no-cache")
            .build()
        return documentClient.newCall(request.withDiagnosticTrace()).awaitResult { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }

    suspend fun checkHealth(url: String): Boolean {
        val request = Request.Builder()
            .url(url)
            .get()
            .cacheControl(CacheControl.FORCE_NETWORK)
            .build()
        return healthClient.newCall(request.withDiagnosticTrace()).awaitResult(Response::isSuccessful)
    }
}

/** 把 OkHttp 异步 Call 接入结构化取消；响应始终在 callback 线程关闭。 */
internal suspend fun <T> Call.awaitResult(transform: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.failure(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching { response.use(transform) }
                    if (continuation.isActive) {
                        continuation.resumeWith(result)
                    }
                }
            },
        )
    }
