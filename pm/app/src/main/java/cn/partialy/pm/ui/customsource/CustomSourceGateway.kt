package cn.partialy.pm.ui.customsource

import android.content.Context
import cn.partialy.pm.customsource.CustomSourceManager
import cn.partialy.pm.customsource.ScriptImportPreview
import cn.partialy.pm.customsource.ScriptValidator
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.CustomSourceRegistry
import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.model.SourceCapability
import cn.partialy.pm.customsource.storage.CustomSourceStore
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
 * 逻辑分支补齐隔离 Runtime Service 与产品级 Manager 后，只需替换此接口绑定即可无痛接通验证与测试。
 */
interface CustomSourceGateway {
    val capabilityFlags: CustomSourceCapabilityFlags

    suspend fun snapshot(): CustomSourceRegistry
    suspend fun configure(enabled: Boolean, mode: ProviderMode): CustomSourceRegistry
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
    suspend fun testSource(id: String): List<SourceCapability>
    suspend fun delete(id: String): CustomSourceRegistry
}

/**
 * 占位隔离校验器：禁止在主进程或 UI 侧直接实例化 QuickJSRuntime 执行第三方脚本。
 */
private object PendingIsolatedScriptValidator : ScriptValidator {
    override suspend fun validate(script: String): List<SourceCapability> {
        error("ISOLATED_RUNTIME_PENDING")
    }
}

@Singleton
class DefaultCustomSourceGateway @Inject constructor(
    @ApplicationContext private val context: Context,
) : CustomSourceGateway {

    override val capabilityFlags = CustomSourceCapabilityFlags(
        isolatedRuntimeReady = false,
        playbackRoutingReady = false,
        testSupported = false,
    )

    private val manager: CustomSourceManager by lazy {
        val rootDir = File(context.noBackupFilesDir, "custom-sources")
        val store = CustomSourceStore(rootDir)
        CustomSourceManager(store = store, validator = PendingIsolatedScriptValidator)
    }

    override suspend fun snapshot(): CustomSourceRegistry = withContext(Dispatchers.IO) {
        manager.snapshot()
    }

    override suspend fun configure(enabled: Boolean, mode: ProviderMode): CustomSourceRegistry =
        withContext(Dispatchers.IO) {
            manager.configure(enabled, mode)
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
            manager.confirmImport(token)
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

    override suspend fun testSource(id: String): List<SourceCapability> =
        withContext(Dispatchers.IO) {
            // CustomSourceManager 尚未提供产品级隔离测试接口，明确上报待接入而不伪造结果。
            error("TEST_RUNTIME_PENDING")
        }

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
