package cn.partialy.pm.ui.player.theme.pkg

import android.content.Context
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.ui.player.theme.data.ThemeConfigRepository
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import cn.partialy.pm.ui.player.theme.settings.StoreCategoryOption
import cn.partialy.pm.ui.player.theme.settings.StoreThemeInstallStatus
import cn.partialy.pm.ui.player.theme.settings.StoreThemeItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import cn.partialy.pm.logging.network.diagnostic
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 在线主题目录与安装实时状态快照。
 */
data class ThemeCatalogState(
    val categories: List<RemoteThemeCategoryDto> = emptyList(),
    val remoteItems: List<RemoteThemeCatalogItem> = emptyList(),
    val installedRecords: Map<String, InstalledThemeRecord> = emptyMap(),
    val downloadProgress: Map<String, Int> = emptyMap(),
    val isOffline: Boolean = false,
    val isRefreshing: Boolean = false,
)

/**
 * 纯 JVM 可测的目录合并器：合并内置主题、本地已安装在线主题与远端目录。
 */
object ThemeCatalogMerger {

    fun mergeStoreItems(
        builtinDefinitions: List<PlayerThemeDefinition>,
        installedDefinitions: List<PlayerThemeDefinition>,
        catalogState: ThemeCatalogState,
    ): List<StoreThemeItem> {
        val resultById = linkedMapOf<String, StoreThemeItem>()
        val installedById = installedDefinitions.associateBy { it.id }

        // 1. 先放内置主题（保持内置顺序）
        builtinDefinitions.forEach { def ->
            val status = if (def.isEngineCompatible) {
                StoreThemeInstallStatus.BUILTIN
            } else {
                StoreThemeInstallStatus.INCOMPATIBLE
            }
            resultById[def.id] = StoreThemeItem(
                id = def.id,
                name = def.name,
                description = def.description,
                categoryId = def.categoryId,
                badgeText = def.badgeText,
                metaNote = def.metaNote,
                source = ThemeSource.BUILTIN,
                status = status,
                version = def.version,
                installedVersion = def.version,
                sizeBytes = 0L,
                config = def.config,
                definition = def,
                downloadProgressPercent = catalogState.downloadProgress[def.id],
            )
        }

        // 2. 合并远端目录条目（支持在线可下载、已安装、有更新、不兼容）
        catalogState.remoteItems.forEach { remote ->
            if (!ThemePackageValidator.isSafeThemeId(remote.id)) return@forEach
            val installedRec = catalogState.installedRecords[remote.id]
            val installedDef = installedById[remote.id]
            val retainInstalled = installedDef != null &&
                (installedDef.version > remote.version || !remote.isCompatible(BuildConfig.VERSION_CODE))
            val existingBuiltin = resultById[remote.id]?.takeIf { it.source == ThemeSource.BUILTIN }

            val status = when {
                !remote.isCompatible(BuildConfig.VERSION_CODE) && installedDef != null -> StoreThemeInstallStatus.INSTALLED
                !remote.isCompatible(BuildConfig.VERSION_CODE) && existingBuiltin != null -> StoreThemeInstallStatus.BUILTIN
                !remote.isCompatible(BuildConfig.VERSION_CODE) -> StoreThemeInstallStatus.INCOMPATIBLE
                installedRec != null && remote.version > installedRec.version -> StoreThemeInstallStatus.UPDATE_AVAILABLE
                installedRec != null -> StoreThemeInstallStatus.INSTALLED
                existingBuiltin != null && remote.version > existingBuiltin.version -> StoreThemeInstallStatus.UPDATE_AVAILABLE
                existingBuiltin != null -> StoreThemeInstallStatus.BUILTIN
                else -> StoreThemeInstallStatus.AVAILABLE
            }
            val effectiveSource = if (existingBuiltin != null && installedRec == null) {
                ThemeSource.BUILTIN
            } else {
                ThemeSource.REMOTE
            }
            resultById[remote.id] = StoreThemeItem(
                id = remote.id,
                name = if (retainInstalled) installedDef!!.name else remote.name.ifBlank { installedDef?.name ?: existingBuiltin?.name ?: remote.id },
                description = if (retainInstalled) installedDef!!.description else remote.description.ifBlank { installedDef?.description ?: existingBuiltin?.description.orEmpty() },
                categoryId = remote.categoryId.ifBlank { installedDef?.categoryId ?: "all" },
                badgeText = remote.badgeText.ifBlank { if (effectiveSource == ThemeSource.BUILTIN) "内置" else "在线" },
                metaNote = remote.metaNote.ifBlank { installedDef?.metaNote.orEmpty() },
                source = effectiveSource,
                status = status,
                version = maxOf(remote.version, installedRec?.version ?: 0, existingBuiltin?.version ?: 0),
                installedVersion = installedRec?.version ?: existingBuiltin?.version,
                sizeBytes = installedRec?.sizeBytes ?: remote.sizeBytes.coerceAtLeast(0L),
                config = installedDef?.config ?: remote.previewConfig.normalized(),
                definition = installedDef ?: existingBuiltin?.definition,
                thumbnailUrl = if (retainInstalled) null else remote.thumbnailUrl,
                downloadProgressPercent = catalogState.downloadProgress[remote.id],
            )
        }

        // 3. 保留离线或远端已下架但本地已安装的在线主题包
        installedDefinitions.forEach { def ->
            val existing = resultById[def.id]
            if (existing != null && (existing.source != ThemeSource.BUILTIN ||
                    catalogState.remoteItems.any { it.id == def.id } || existing.version >= def.version)) return@forEach
            val rec = catalogState.installedRecords[def.id]
            resultById[def.id] = StoreThemeItem(
                id = def.id,
                name = def.name,
                description = def.description,
                categoryId = def.categoryId,
                badgeText = def.badgeText,
                metaNote = def.metaNote,
                source = ThemeSource.REMOTE,
                status = if (def.isEngineCompatible) StoreThemeInstallStatus.INSTALLED else StoreThemeInstallStatus.INCOMPATIBLE,
                version = rec?.version ?: def.version,
                installedVersion = rec?.version ?: def.version,
                sizeBytes = rec?.sizeBytes ?: 0L,
                config = def.config,
                definition = def,
                downloadProgressPercent = catalogState.downloadProgress[def.id],
            )
        }

        return resultById.values.toList()
    }

    fun resolveCategories(
        defaultCategories: List<StoreCategoryOption>,
        remoteCategories: List<RemoteThemeCategoryDto>,
    ): List<StoreCategoryOption> {
        if (remoteCategories.isEmpty()) return defaultCategories
        val byId = linkedMapOf<String, StoreCategoryOption>()
        defaultCategories.forEach { byId[it.id] = it }
        remoteCategories.forEach { dto ->
            val id = dto.id.trim()
            val label = dto.label.trim()
            if (id.isNotEmpty() && label.isNotEmpty()) {
                byId[id] = StoreCategoryOption(id, label)
            }
        }
        return byId.values.toList()
    }
}

/**
 * 进程级在线主题包仓库：
 * - 负责目录拉取与本地离线缓存、单飞流式下载、SHA-256 + ZIP 安全校验、原子安装与卸载回退
 * - 通过 ThemeConfigRepository.registerRemoteThemesProvider 接入统一注册表，保持单向依赖
 */
class ThemePackageRepository private constructor(
    private val appContext: Context,
) {
    val store: ThemePackageStore = ThemePackageStore(
        rootDir = File(appContext.filesDir, ThemePackageStore.ROOT_DIR_REL),
    )

    private val httpClient: OkHttpClient = OkHttpClient.Builder().diagnostic("theme_package")
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val inFlightDownloads = ConcurrentHashMap<String, Boolean>()
    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<ThemeCatalogState> = _state.asStateFlow()

    @Volatile
    private var cachedInstalledDefinitions: List<PlayerThemeDefinition>? = null

    private fun loadInitialState(): ThemeCatalogState {
        store.cleanupStaleStaging()
        val cachedCatalog = store.readCatalogCache()
        val installedMap = store.readInstalledRecords().associateBy { it.id }
        return ThemeCatalogState(
            categories = cachedCatalog?.categories.orEmpty(),
            remoteItems = cachedCatalog?.items.orEmpty(),
            installedRecords = installedMap,
            isOffline = false,
        )
    }

    fun loadInstalledDefinitions(): List<PlayerThemeDefinition> {
        cachedInstalledDefinitions?.let { return it }
        return synchronized(this) {
            cachedInstalledDefinitions?.let { return it }
            store.loadInstalledDefinitions().also { cachedInstalledDefinitions = it }
        }
    }

    fun findRemoteCatalogItem(themeId: String): RemoteThemeCatalogItem? =
        _state.value.remoteItems.firstOrNull { it.id == themeId }

    fun buildMergedStoreItems(builtinDefinitions: List<PlayerThemeDefinition>): List<StoreThemeItem> =
        ThemeCatalogMerger.mergeStoreItems(
            builtinDefinitions = builtinDefinitions,
            installedDefinitions = loadInstalledDefinitions(),
            catalogState = _state.value,
        )

    suspend fun refreshCatalog(catalogEndpointUrl: String) = withContext(Dispatchers.IO) {
        if (catalogEndpointUrl.isBlank()) return@withContext
        _state.update { it.copy(isRefreshing = true) }

        val separator = if (catalogEndpointUrl.contains('?')) '&' else '?'
        val fullUrl = "${catalogEndpointUrl}${separator}engineVersion=${ThemeIds.ENGINE_VERSION}&appVersionCode=${BuildConfig.VERSION_CODE}&catalogProtocol=2"
        val request = Request.Builder()
            .url(fullUrl)
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                when (response.code) {
                    in 200..299 -> {
                        val body = response.body?.string().orEmpty()
                        val parsed = runCatching {
                            ThemeCatalogCodec.decode(body, fullUrl)
                        }.getOrNull()
                        if (parsed != null) {
                            store.writeCatalogCache(parsed)
                            _state.update { current ->
                                current.copy(
                                    categories = parsed.categories,
                                    remoteItems = parsed.items,
                                    installedRecords = store.readInstalledRecords().associateBy { it.id },
                                    isOffline = false,
                                    isRefreshing = false,
                                )
                            }
                        } else {
                            _state.update { it.copy(isRefreshing = false, isOffline = true) }
                        }
                    }
                    404, 204 -> {
                        // 服务端尚未上线主题目录接口时静默降级，不误报离线错误
                        _state.update {
                            it.copy(
                                installedRecords = store.readInstalledRecords().associateBy { rec -> rec.id },
                                isOffline = false,
                                isRefreshing = false,
                            )
                        }
                    }
                    else -> {
                        _state.update {
                            it.copy(
                                installedRecords = store.readInstalledRecords().associateBy { rec -> rec.id },
                                isOffline = true,
                                isRefreshing = false,
                            )
                        }
                    }
                }
            }
        } catch (_: IOException) {
            _state.update {
                it.copy(
                    installedRecords = store.readInstalledRecords().associateBy { rec -> rec.id },
                    isOffline = true,
                    isRefreshing = false,
                )
            }
        } catch (_: Throwable) {
            _state.update { it.copy(isRefreshing = false, isOffline = true) }
        }
    }

    /**
     * 单飞流式下载、校验并原子安装远端主题包。
     */
    suspend fun downloadAndInstall(item: RemoteThemeCatalogItem): Result<PlayerThemeDefinition> =
        withContext(Dispatchers.IO) {
            if (!item.isCompatible(BuildConfig.VERSION_CODE)) {
                return@withContext Result.failure(IllegalStateException("当前客户端版本不支持该主题"))
            }
            if (!ThemePackageValidator.isSafeThemeId(item.id) || item.version < 1 ||
                !item.sha256.matches(Regex("[a-fA-F0-9]{64}")) ||
                item.sizeBytes !in 1..ThemePackageValidator.MAX_ZIP_BYTES) {
                return@withContext Result.failure(IllegalArgumentException("主题包目录校验信息不完整"))
            }
            if (item.packageUrl.isBlank()) {
                return@withContext Result.failure(IllegalArgumentException("主题包下载地址为空"))
            }
            if (inFlightDownloads.putIfAbsent(item.id, true) != null) {
                return@withContext Result.failure(IllegalStateException("主题正在下载中"))
            }

            val workspace = store.createStagingWorkspace()
            val zipFile = File(workspace, "${item.id}.zip")
            try {
                updateProgress(item.id, 1)
                val request = Request.Builder().url(item.packageUrl).get().build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(IOException("下载失败 (HTTP ${response.code})"))
                    }
                    val body = response.body ?: return@withContext Result.failure(IOException("下载响应体为空"))
                    val expectedLen = body.contentLength().takeIf { it > 0L } ?: item.sizeBytes.takeIf { it > 0L } ?: -1L
                    var downloaded = 0L
                    var lastReportedPct = 1
                    val buffer = ByteArray(16 * 1024)

                    body.byteStream().use { input ->
                        FileOutputStream(zipFile).use { output ->
                            while (true) {
                                val read = input.read(buffer)
                                if (read <= 0) break
                                downloaded += read
                                if (downloaded > ThemePackageValidator.MAX_ZIP_BYTES) {
                                    return@withContext Result.failure(IOException("主题包体积超过 12MB 安全上限"))
                                }
                                output.write(buffer, 0, read)
                                if (expectedLen > 0L) {
                                    val pct = ((downloaded.toDouble() / expectedLen.toDouble()) * 85.0)
                                        .roundToInt()
                                        .coerceIn(1, 85)
                                    if (pct >= lastReportedPct + 2) {
                                        lastReportedPct = pct
                                        updateProgress(item.id, pct)
                                    }
                                }
                            }
                        }
                    }
                }

                if (zipFile.length() != item.sizeBytes) {
                    return@withContext Result.failure(IOException("主题包大小校验失败"))
                }
                updateProgress(item.id, 90)
                val installResult = store.installFromZip(
                    zipFile = zipFile,
                    expectedThemeId = item.id,
                    expectedVersion = item.version,
                    expectedSha256 = item.sha256,
                )
                if (installResult.isSuccess) {
                    updateProgress(item.id, 100)
                    invalidateInstalledCacheAndRefreshState()
                }
                installResult
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                workspace.deleteRecursively()
                inFlightDownloads.remove(item.id)
                clearProgress(item.id)
            }
        }

    /**
     * 卸载指定在线主题包；若该主题正在使用中，自动安全回退到默认内置主题。
     */
    suspend fun uninstallPackage(themeId: String): Boolean = withContext(Dispatchers.IO) {
        val removed = store.uninstall(themeId)
        invalidateInstalledCacheAndRefreshState()
        val profile = ThemeConfigRepository.read(appContext)
        if (profile.refreshed.selectedThemeId == themeId) {
            val fallbackId = ThemeConfigRepository.registry(appContext).defaultRefreshedThemeId()
            ThemeConfigRepository.selectRefreshedTheme(appContext, fallbackId)
        }
        removed
    }

    private fun invalidateInstalledCacheAndRefreshState() {
        synchronized(this) {
            cachedInstalledDefinitions = null
        }
        val records = store.readInstalledRecords().associateBy { it.id }
        _state.update { it.copy(installedRecords = records) }
    }

    private fun updateProgress(themeId: String, pct: Int) {
        _state.update { it.copy(downloadProgress = it.downloadProgress + (themeId to pct.coerceIn(0, 100))) }
    }

    private fun clearProgress(themeId: String) {
        _state.update { it.copy(downloadProgress = it.downloadProgress - themeId) }
    }

    companion object {
        const val CATALOG_API_PATH = "/api/client/player-themes/catalog"

        @Volatile
        private var instance: ThemePackageRepository? = null

        fun shared(context: Context): ThemePackageRepository =
            instance ?: synchronized(this) {
                instance ?: ThemePackageRepository(context.applicationContext).also { repo ->
                    instance = repo
                    ThemeConfigRepository.registerRemoteThemesProvider { repo.loadInstalledDefinitions() }
                }
            }

        /**
         * 在 Application.onCreate() 中尽早注册，保证主播放页冷启动即可解析已安装的在线主题包。
         */
        fun install(context: Context) {
            shared(context)
        }
    }
}
