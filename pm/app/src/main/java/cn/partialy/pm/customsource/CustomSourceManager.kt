package cn.partialy.pm.customsource
import cn.partialy.pm.customsource.model.*
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import cn.partialy.pm.customsource.storage.CustomSourceStore
import java.security.MessageDigest
import java.util.UUID

data class ScriptImportPreview(val token: String, val metadata: ScriptMetadata, val sha256: String, val bytes: Int)
fun interface ScriptValidator { suspend fun validate(script: String): List<SourceCapability> }

/** 供后续 UI ViewModel 调用；预览不执行代码，确认后交给隔离运行内核。 */
class CustomSourceManager(private val store: CustomSourceStore, private val validator: ScriptValidator) {
    private data class Pending(val script: String, val expires: Long, val revision: Long, val updateId: String? = null)
    private val pending = mutableMapOf<String, Pending>()
    fun snapshot() = store.snapshot()
    fun configure(enabled: Boolean, mode: ProviderMode) = store.configure(enabled, mode)
    fun setEnabled(id: String, enabled: Boolean) = store.setEnabled(id, enabled)
    fun reorder(ids: List<String>) = store.reorder(ids)
    fun delete(id: String) = store.remove(id)
    fun readCode(id: String) = store.readCode(id)
    @Synchronized fun preview(script: String, updateId: String? = null): ScriptImportPreview {
        val bytes = script.toByteArray(Charsets.UTF_8)
        require(bytes.size <= CustomSourceLimits.MAX_SCRIPT_BYTES) { "SCRIPT_TOO_LARGE" }
        val now = System.currentTimeMillis()
        pending.entries.removeAll { it.value.expires <= now }
        require(pending.size < 3) { "IMPORT_BUSY" }
        val metadata = LxProtocolAdapter.parseMetadata(script)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        val snapshot = store.snapshot()
        require(updateId == null || snapshot.scripts.any { it.id == updateId }) { "SCRIPT_NOT_FOUND" }
        require(snapshot.scripts.none { it.sha256 == sha }) { "DUPLICATE_SCRIPT" }
        val token = UUID.randomUUID().toString()
        pending[token] = Pending(script, now + 120000, snapshot.revision, updateId)
        return ScriptImportPreview(token, metadata, sha, bytes.size)
    }
    fun previewRollback(id: String) = preview(store.readPreviousCode(id), id)
    @Synchronized fun cancel(token: String) { pending.remove(token) }
    private fun take(token: String): Pending = synchronized(this) { pending.remove(token) ?: error("IMPORT_EXPIRED") }
    suspend fun confirmImport(token: String): CustomSourceRecord {
        val p = take(token)
        require(p.expires > System.currentTimeMillis()) { "IMPORT_EXPIRED" }
        require(p.revision == store.snapshot().revision) { "IMPORT_STALE" }
        val caps = validator.validate(p.script)
        require(p.revision == store.snapshot().revision) { "IMPORT_STALE" }
        return if(p.updateId != null) store.updateValidated(p.updateId, p.script, caps, p.revision) else store.importValidated(p.script, caps, expectedRevision = p.revision)
    }
}
