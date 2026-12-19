package cn.partialy.pm.ui.customsource

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.ProviderMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class CustomSourceViewModel @Inject constructor(
    private val application: Application,
    private val gateway: CustomSourceGateway,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        CustomSourceUiState(capabilities = gateway.capabilityFlags)
    )
    val uiState: StateFlow<CustomSourceUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<CustomSourceUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CustomSourceUiEvent> = _events.asSharedFlow()

    private var previewJob: Job? = null
    private var loadGeneration = 0L

    init {
        viewModelScope.launch {
            gateway.registry.collect { snapshot ->
                _uiState.update { state ->
                    if (snapshot.revision > state.registry.revision) state.copy(registry = snapshot) else state
                }
            }
        }
        refresh(silent = false)
    }

    fun refresh(silent: Boolean = false) {
        val generation = ++loadGeneration
        if (!silent) {
            _uiState.update { it.copy(loading = true, loadError = null) }
        }
        viewModelScope.launch {
            try {
                val snapshot = gateway.snapshot()
                if (generation != loadGeneration) return@launch
                _uiState.update {
                    it.copy(
                        registry = if (snapshot.revision >= it.registry.revision) snapshot else it.registry,
                        loading = false,
                        loadError = null,
                        capabilities = gateway.capabilityFlags,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (generation != loadGeneration) return@launch
                val detail = CustomSourceDisplayMapper.formatError(e)
                _uiState.update { it.copy(loading = false, loadError = detail) }
                if (!silent) emitMessage(CustomSourceMessageType.ERROR, detail)
            }
        }
    }

    fun setMasterEnabled(enabled: Boolean) {
        val current = _uiState.value
        if (current.savingConfig || current.registry.enabled == enabled) return
        _uiState.update { it.copy(savingConfig = true) }
        viewModelScope.launch {
            try {
                val updated = gateway.configure(enabled, current.registry.playbackMode)
                _uiState.update { it.copy(registry = updated, savingConfig = false) }
                val message = if (enabled) {
                    if (gateway.capabilityFlags.playbackRoutingReady) "已启用自定义音源"
                    else "已开启自定义音源配置（播放链路待适配）"
                } else {
                    "已关闭自定义音源"
                }
                emitMessage(CustomSourceMessageType.SUCCESS, message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(savingConfig = false) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun setPlaybackMode(mode: ProviderMode) {
        val current = _uiState.value
        if (current.savingConfig || current.registry.playbackMode == mode) return
        _uiState.update { it.copy(savingConfig = true) }
        viewModelScope.launch {
            try {
                val updated = gateway.configure(current.registry.enabled, mode)
                _uiState.update { it.copy(registry = updated, savingConfig = false) }
                emitMessage(CustomSourceMessageType.SUCCESS, "播放取链策略已保存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(savingConfig = false) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun setDownloadMode(mode:ProviderMode) {
        val current=_uiState.value
        if(current.savingConfig||current.registry.downloadMode==mode)return
        _uiState.update{it.copy(savingConfig=true)}
        viewModelScope.launch {
            try{
                val updated=gateway.configureDownload(mode)
                _uiState.update{it.copy(registry=updated,savingConfig=false)}
                emitMessage(CustomSourceMessageType.SUCCESS,"下载取链策略已保存")
            }catch(e:CancellationException){throw e}catch(e:Throwable){
                _uiState.update{it.copy(savingConfig=false)}
                emitMessage(CustomSourceMessageType.ERROR,CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun setScriptEnabled(id: String, enabled: Boolean) {
        val current = _uiState.value
        if (current.busyScriptId != null || current.reordering) return
        val existing = current.findScript(id) ?: return
        if (existing.enabled == enabled) return
        _uiState.update { it.copy(busyScriptId = id, busyAction = "toggle") }
        viewModelScope.launch {
            try {
                val updated = gateway.setEnabled(id, enabled)
                _uiState.update {
                    it.copy(registry = updated, busyScriptId = null, busyAction = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun reorder(ids: List<String>) {
        val current = _uiState.value
        if (current.reordering || current.busyScriptId != null) return
        val currentIds = current.scripts.map { it.id }
        if (ids == currentIds || ids.size != currentIds.size) return
        _uiState.update { it.copy(reordering = true) }
        viewModelScope.launch {
            try {
                val updated = gateway.reorder(ids)
                _uiState.update { it.copy(registry = updated, reordering = false) }
                emitMessage(CustomSourceMessageType.SUCCESS, "优先级排序已保存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(reordering = false) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
                refresh(silent = true)
            }
        }
    }

    fun previewFromSafUri(uri: Uri, updateTarget: CustomSourceRecord? = null) {
        val current = _uiState.value
        if (current.previewLoading || current.confirming) return
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            cancelActivePreviewInternal()
            _uiState.update { it.copy(previewLoading = true) }
            try {
                val displayName = withContext(Dispatchers.IO) { queryDisplayName(uri) }
                if (!displayName.isNullOrBlank() && !displayName.lowercase(Locale.US).endsWith(".js")) {
                    error("ONLY_JS_FILE")
                }
                val resolver = application.contentResolver
                val preview = gateway.previewFile(
                    open = {
                        resolver.openInputStream(uri)
                            ?: throw IOException("无法打开所选脚本文件")
                    },
                    updateId = updateTarget?.id,
                )
                val intent = if (updateTarget != null) {
                    CustomSourcePreviewIntent.UPDATE_FILE
                } else {
                    CustomSourcePreviewIntent.IMPORT_FILE
                }
                _uiState.update {
                    it.copy(
                        previewLoading = false,
                        activePreview = CustomSourcePreviewState(
                            preview = preview,
                            intent = intent,
                            targetId = updateTarget?.id,
                            targetName = updateTarget?.metadata?.name,
                        ),
                    )
                }
                _events.emit(CustomSourceUiEvent.ShowPreviewSheet)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(previewLoading = false) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(previewLoading = false) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun previewFromUrl(rawUrl: String, updateTarget: CustomSourceRecord? = null) {
        val current = _uiState.value
        if (current.previewLoading || current.confirming) return
        val validationError = CustomSourceDisplayMapper.validateHttpsUrl(rawUrl)
        if (validationError != null) {
            emitMessage(CustomSourceMessageType.ERROR, validationError)
            return
        }
        val trimmed = rawUrl.trim()
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            cancelActivePreviewInternal()
            _uiState.update { it.copy(previewLoading = true) }
            try {
                val preview = gateway.previewUrl(trimmed, updateTarget?.id)
                val intent = if (updateTarget != null) {
                    CustomSourcePreviewIntent.UPDATE_URL
                } else {
                    CustomSourcePreviewIntent.IMPORT_URL
                }
                _uiState.update {
                    it.copy(
                        previewLoading = false,
                        activePreview = CustomSourcePreviewState(
                            preview = preview,
                            intent = intent,
                            targetId = updateTarget?.id,
                            targetName = updateTarget?.metadata?.name,
                            sourceUrl = trimmed,
                        ),
                    )
                }
                _events.emit(CustomSourceUiEvent.ShowPreviewSheet)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(previewLoading = false) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(previewLoading = false) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun checkUpdate(record: CustomSourceRecord) {
        val current = _uiState.value
        if (current.previewLoading || current.confirming || current.busyScriptId != null) return
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            cancelActivePreviewInternal()
            _uiState.update { it.copy(previewLoading = true, busyScriptId = record.id, busyAction = "check_update") }
            try {
                val preview = gateway.checkUpdate(record.id)
                _uiState.update {
                    it.copy(
                        previewLoading = false,
                        busyScriptId = null,
                        busyAction = null,
                        activePreview = CustomSourcePreviewState(
                            preview = preview,
                            intent = CustomSourcePreviewIntent.CHECK_UPDATE,
                            targetId = record.id,
                            targetName = record.metadata.name,
                            sourceUrl = record.importUrl,
                        ),
                    )
                }
                _events.emit(CustomSourceUiEvent.ShowPreviewSheet)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(previewLoading = false, busyScriptId = null, busyAction = null) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(previewLoading = false, busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun previewRollback(record: CustomSourceRecord) {
        val current = _uiState.value
        if (current.previewLoading || current.confirming || current.busyScriptId != null) return
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            cancelActivePreviewInternal()
            _uiState.update { it.copy(previewLoading = true, busyScriptId = record.id, busyAction = "rollback") }
            try {
                val preview = gateway.previewRollback(record.id)
                _uiState.update {
                    it.copy(
                        previewLoading = false,
                        busyScriptId = null,
                        busyAction = null,
                        activePreview = CustomSourcePreviewState(
                            preview = preview,
                            intent = CustomSourcePreviewIntent.ROLLBACK,
                            targetId = record.id,
                            targetName = record.metadata.name,
                        ),
                    )
                }
                _events.emit(CustomSourceUiEvent.ShowPreviewSheet)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(previewLoading = false, busyScriptId = null, busyAction = null) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(previewLoading = false, busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun confirmActivePreview() {
        val current = _uiState.value
        val active = current.activePreview ?: return
        if (current.confirming) return
        if (!gateway.capabilityFlags.isolatedRuntimeReady) {
            emitMessage(
                CustomSourceMessageType.WARNING,
                "隔离运行服务待接入，暂无法完成脚本校验与入库",
            )
            return
        }
        _uiState.update { it.copy(confirming = true) }
        viewModelScope.launch {
            try {
                gateway.confirmImport(active.preview.token)
                val updated = gateway.snapshot()
                _uiState.update {
                    it.copy(
                        registry = updated,
                        confirming = false,
                        activePreview = null,
                    )
                }
                val text = when (active.intent) {
                    CustomSourcePreviewIntent.ROLLBACK -> "已回滚至上一版本"
                    CustomSourcePreviewIntent.CHECK_UPDATE,
                    CustomSourcePreviewIntent.UPDATE_FILE,
                    CustomSourcePreviewIntent.UPDATE_URL -> "音源更新完成"
                    else -> "音源已导入（默认停用）"
                }
                emitMessage(CustomSourceMessageType.SUCCESS, text)
                _events.emit(CustomSourceUiEvent.CloseImportSheet)
            } catch (e: CancellationException) {
                _uiState.update { it.copy(confirming = false) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(confirming = false, activePreview = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun cancelActivePreview() {
        previewJob?.cancel()
        previewJob = null
        viewModelScope.launch {
            cancelActivePreviewInternal()
        }
    }

    private suspend fun cancelActivePreviewInternal() {
        val token = _uiState.value.activePreview?.preview?.token
        _uiState.update { it.copy(activePreview = null, previewLoading = false) }
        if (token != null) {
            runCatching { gateway.cancelPreview(token) }
        }
    }

    fun testSource(record: CustomSourceRecord) {
        val current = _uiState.value
        if (current.busyScriptId != null) return
        if (!gateway.capabilityFlags.testSupported) {
            emitMessage(
                CustomSourceMessageType.WARNING,
                "隔离运行服务待接入，暂不支持音源能力测试",
            )
            return
        }
        _uiState.update { it.copy(busyScriptId = record.id, busyAction = "test") }
        val key = "${record.id}:${record.sha256}"
        viewModelScope.launch {
            try {
                val capabilities = gateway.testSource(record.id)
                val summary = CustomSourceTestSummary(
                    ok = true,
                    capabilities = capabilities,
                    message = "隔离初始化与能力校验通过（仅验证脚本加载与声明能力，不代表真实歌曲播放成功）",
                    testedAt = System.currentTimeMillis(),
                )
                _uiState.update {
                    it.copy(
                        busyScriptId = null,
                        busyAction = null,
                        testResults = it.testResults + (key to summary),
                    )
                }
                emitMessage(CustomSourceMessageType.SUCCESS, "隔离初始化与能力校验通过")
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                throw e
            } catch (e: Throwable) {
                val msg = CustomSourceDisplayMapper.formatError(e)
                val summary = CustomSourceTestSummary(
                    ok = false,
                    capabilities = emptyList(),
                    message = msg,
                    testedAt = System.currentTimeMillis(),
                )
                _uiState.update {
                    it.copy(
                        busyScriptId = null,
                        busyAction = null,
                        testResults = it.testResults + (key to summary),
                    )
                }
                emitMessage(CustomSourceMessageType.ERROR, msg)
            }
        }
    }

    fun readCode(record: CustomSourceRecord) {
        val current = _uiState.value
        if (current.busyScriptId != null) return
        _uiState.update { it.copy(busyScriptId = record.id, busyAction = "code") }
        viewModelScope.launch {
            try {
                val code = gateway.readCode(record.id)
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                _events.emit(
                    CustomSourceUiEvent.OpenCodeSheet(
                        title = record.metadata.name.ifBlank { "未命名音源" },
                        code = code,
                    )
                )
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun requestExport(record: CustomSourceRecord) {
        if (_uiState.value.busyScriptId != null) return
        val safeBase = record.metadata.name
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .ifBlank { "custom-source" }
        _events.tryEmit(CustomSourceUiEvent.RequestSafExport(record.id, "$safeBase.js"))
    }

    fun exportToSafUri(scriptId: String, uri: Uri) {
        if (_uiState.value.busyScriptId != null) return
        _uiState.update { it.copy(busyScriptId = scriptId, busyAction = "export") }
        viewModelScope.launch {
            try {
                val resolver = application.contentResolver
                gateway.exportScript(scriptId) {
                    resolver.openOutputStream(uri)
                        ?: throw IOException("无法写入导出文件")
                }
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.SUCCESS, "脚本已导出")
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    fun deleteScript(id: String) {
        if (_uiState.value.busyScriptId != null) return
        _uiState.update { it.copy(busyScriptId = id, busyAction = "delete") }
        viewModelScope.launch {
            try {
                val updated = gateway.delete(id)
                _uiState.update {
                    it.copy(registry = updated, busyScriptId = null, busyAction = null)
                }
                emitMessage(CustomSourceMessageType.SUCCESS, "已删除自定义音源")
            } catch (e: CancellationException) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                throw e
            } catch (e: Throwable) {
                _uiState.update { it.copy(busyScriptId = null, busyAction = null) }
                emitMessage(CustomSourceMessageType.ERROR, CustomSourceDisplayMapper.formatError(e))
            }
        }
    }

    override fun onCleared() {
        previewJob?.cancel()
        val token = _uiState.value.activePreview?.preview?.token
        if (token != null) {
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { gateway.cancelPreview(token) }
            }
        }
        super.onCleared()
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        application.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()

    private fun emitMessage(type: CustomSourceMessageType, text: String) {
        _events.tryEmit(CustomSourceUiEvent.ShowMessage(type, text))
    }
}
