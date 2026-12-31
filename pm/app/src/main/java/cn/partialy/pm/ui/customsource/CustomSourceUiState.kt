package cn.partialy.pm.ui.customsource

import cn.partialy.pm.customsource.ScriptImportPreview
import cn.partialy.pm.customsource.CustomSourcePlatformProbe
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.CustomSourceRegistry

enum class CustomSourcePreviewIntent {
    IMPORT_FILE,
    IMPORT_URL,
    UPDATE_FILE,
    UPDATE_URL,
    CHECK_UPDATE,
    ROLLBACK,
}

data class CustomSourcePreviewState(
    val preview: ScriptImportPreview,
    val intent: CustomSourcePreviewIntent,
    val targetId: String? = null,
    val targetName: String? = null,
    val sourceUrl: String? = null,
)

data class CustomSourceTestSummary(
    val platforms: List<CustomSourcePlatformProbe> = emptyList(),
    val error: String? = null,
)

data class CustomSourceTestState(
    val sha256: String,
    val running: Boolean,
    val summary: CustomSourceTestSummary? = null,
)

data class CustomSourceUiState(
    val registry: CustomSourceRegistry = CustomSourceRegistry(),
    val loading: Boolean = true,
    val loadError: String? = null,
    val savingConfig: Boolean = false,
    val reordering: Boolean = false,
    val previewLoading: Boolean = false,
    val confirming: Boolean = false,
    val busyScriptId: String? = null,
    val busyAction: String? = null,
    val activePreview: CustomSourcePreviewState? = null,
    val tests: Map<String, CustomSourceTestState> = emptyMap(),
    val capabilities: CustomSourceCapabilityFlags = CustomSourceCapabilityFlags(
        isolatedRuntimeReady = false,
        playbackRoutingReady = false,
        testSupported = false,
    ),
) {
    val scripts: List<CustomSourceRecord>
        get() = registry.scripts.sortedBy { it.priority }

    fun testFor(record: CustomSourceRecord): CustomSourceTestState? =
        tests[record.id]?.takeIf { it.sha256 == record.sha256 }

    fun findScript(id: String): CustomSourceRecord? =
        registry.scripts.firstOrNull { it.id == id }
}

enum class CustomSourceMessageType {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

sealed interface CustomSourceUiEvent {
    data class ShowMessage(val type: CustomSourceMessageType, val text: String) : CustomSourceUiEvent
    data object ShowPreviewSheet : CustomSourceUiEvent
    data class CloseImportSheet(val backgroundTestStarted: Boolean) : CustomSourceUiEvent
    data class OpenCodeSheet(val title: String, val code: String) : CustomSourceUiEvent
    data class RequestSafExport(val scriptId: String, val suggestedFileName: String) : CustomSourceUiEvent
}
