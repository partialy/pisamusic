package cn.partialy.pm.customsource.model
enum class ProviderMode { builtin, custom_first, builtin_first, custom_only }
enum class ResourcePurpose { PLAY, DOWNLOAD }
fun CustomSourceRegistry.modeFor(purpose: ResourcePurpose): ProviderMode =
    if (purpose == ResourcePurpose.PLAY) playbackMode else downloadMode
data class ScriptMetadata(val name: String, val description: String = "", val version: String = "", val author: String = "", val homepage: String = "")
data class SourceCapability(val source: String, val qualities: List<String>)
data class CustomSourceRecord(val id: String, val sha256: String, val metadata: ScriptMetadata, val enabled: Boolean = false, val priority: Int, val capabilities: List<SourceCapability>, val importUrl: String? = null, val importedAt: Long, val updatedAt: Long, val previousSha256: String? = null)
data class CustomSourceRegistry(val schemaVersion: Int = 1, val enabled: Boolean = false, val playbackMode: ProviderMode = ProviderMode.custom_first, val revision: Long = 0, val scripts: List<CustomSourceRecord> = emptyList(), val downloadMode: ProviderMode = ProviderMode.builtin)
object CustomSourceLimits {
    const val MAX_SCRIPTS = 50
    const val MAX_SCRIPT_BYTES = 5 * 1024 * 1024
    const val TIMEOUT_MS = 30_000L
    val platforms = setOf("kg", "wy", "tx", "kw", "mg")
    val qualities = listOf("128k", "320k", "flac", "flac24bit")
}
