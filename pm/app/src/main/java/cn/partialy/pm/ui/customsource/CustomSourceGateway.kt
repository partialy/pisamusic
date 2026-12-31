package cn.partialy.pm.ui.customsource

import cn.partialy.pm.customsource.CustomSourceManager
import cn.partialy.pm.customsource.ScriptImportPreview
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.CustomSourceRegistry
import cn.partialy.pm.customsource.model.ProviderMode
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class CustomSourceCapabilityFlags(
    val isolatedRuntimeReady: Boolean,
    val playbackRoutingReady: Boolean,
    val testSupported: Boolean,
)

/**
 * PM 自定义音源 UI 与底层管理逻辑的适配边界。
 * 使用 Hilt 单例管理器；初始化验证由隔离 Service 执行。
 */
interface CustomSourceGateway {
    val capabilityFlags: CustomSourceCapabilityFlags
    val registry: StateFlow<CustomSourceRegistry>
    val tests: StateFlow<Map<String, CustomSourceTestState>>

    suspend fun snapshot(): CustomSourceRegistry
    suspend fun configure(enabled: Boolean, mode: ProviderMode): CustomSourceRegistry
    suspend fun configureDownload(mode:ProviderMode):CustomSourceRegistry
    suspend fun setEnabled(id: String, enabled: Boolean): CustomSourceRegistry
    suspend fun reorder(ids: List<String>): CustomSourceRegistry
    suspend fun previewFile(open: () -> InputStream, updateId: String? = null): ScriptImportPreview
    suspend fun previewUrl(rawUrl: String, updateId: String? = null): ScriptImportPreview
    suspend fun checkUpdate(id: String): ScriptImportPreview
    suspend fun previewRollback(id: String): ScriptImportPreview
    suspend fun confirmImport(token: String): CustomSourceRecord
    suspend fun cancelPreview(token: String)
    suspend fun readCode(id: String): String
    suspend fun exportScript(id: String, openOutput: () -> OutputStream)
    fun testSource(record: CustomSourceRecord)
    suspend fun delete(id: String): CustomSourceRegistry
}

@Singleton
class DefaultCustomSourceGateway @Inject constructor(
    private val manager: CustomSourceManager,
    private val testCoordinator: CustomSourceTestCoordinator,
) : CustomSourceGateway {

    override val registry: StateFlow<CustomSourceRegistry> get() = manager.registry
    override val tests: StateFlow<Map<String, CustomSourceTestState>> get() = testCoordinator.tests
    override val capabilityFlags = CustomSourceCapabilityFlags(
        isolatedRuntimeReady = true,
        playbackRoutingReady = true,
        testSupported = true,
    )


    override suspend fun snapshot(): CustomSourceRegistry = withContext(Dispatchers.IO) {
        manager.snapshot()
    }

    override suspend fun configure(enabled: Boolean, mode: ProviderMode): CustomSourceRegistry =
        withContext(Dispatchers.IO) {
            manager.configure(enabled, mode)
            manager.snapshot()
        }

    override suspend fun configureDownload(mode:ProviderMode):CustomSourceRegistry=withContext(Dispatchers.IO){
        manager.configureDownload(mode)
        manager.snapshot()
    }

    override suspend fun setEnabled(id: String, enabled: Boolean): CustomSourceRegistry =
        withContext(Dispatchers.IO) {
            manager.setEnabled(id, enabled)
            manager.snapshot()
        }

    override suspend fun reorder(ids: List<String>): CustomSourceRegistry =
        withContext(Dispatchers.IO) {
            manager.reorder(ids)
            manager.snapshot()
        }

    override suspend fun previewFile(
        open: () -> InputStream,
        updateId: String?,
    ): ScriptImportPreview = withContext(Dispatchers.IO) {
        manager.previewFile(open, updateId)
    }

    override suspend fun previewUrl(
        rawUrl: String,
        updateId: String?,
    ): ScriptImportPreview = withContext(Dispatchers.IO) {
        manager.previewUrl(rawUrl, updateId)
    }

    override suspend fun checkUpdate(id: String): ScriptImportPreview =
        withContext(Dispatchers.IO) {
            manager.checkUpdate(id)
        }

    override suspend fun previewRollback(id: String): ScriptImportPreview =
        withContext(Dispatchers.IO) {
            manager.previewRollback(id)
        }

    override suspend fun confirmImport(token: String): CustomSourceRecord =
        withContext(Dispatchers.IO) {
            manager.confirmImport(token) { testCoordinator.start(it, announce = false) }
        }

    override suspend fun cancelPreview(token: String) = withContext(Dispatchers.IO) {
        manager.cancel(token)
    }

    override suspend fun readCode(id: String): String = withContext(Dispatchers.IO) {
        manager.readCode(id)
    }

    override suspend fun exportScript(id: String, openOutput: () -> OutputStream) =
        withContext(Dispatchers.IO) {
            val code = manager.readCode(id)
            openOutput().use { stream ->
                stream.write(code.toByteArray(Charsets.UTF_8))
                stream.flush()
            }
        }

    override fun testSource(record: CustomSourceRecord) = testCoordinator.start(record)

    override suspend fun delete(id: String): CustomSourceRegistry = withContext(Dispatchers.IO) {
        manager.delete(id)
        manager.snapshot()
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CustomSourceUiModule {
    @Binds
    @Singleton
    abstract fun bindCustomSourceGateway(impl: DefaultCustomSourceGateway): CustomSourceGateway
}
