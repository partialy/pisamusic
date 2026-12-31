package cn.partialy.pm.customsource.storage
import android.util.AtomicFile
import cn.partialy.pm.customsource.model.*
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import com.google.gson.Gson
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.UUID

/** 仅接受宿主隔离初始化验证后的能力声明；不直接面向 UI。 */
class CustomSourceStore(private val root: File) {
    private val gson = Gson()
    private val registryFile = AtomicFile(File(root, "registry.json"))
    private var state: CustomSourceRegistry
    init {
        root.mkdirs()
        state = if (registryFile.baseFile.exists() || File(root, "registry.json.bak").exists())
            registryFile.openRead().bufferedReader(Charsets.UTF_8).use { gson.fromJson(it, CustomSourceRegistry::class.java) }
        else CustomSourceRegistry()
        require(state.schemaVersion == 1 && state.scripts.size <= CustomSourceLimits.MAX_SCRIPTS)
        require(state.scripts.map { it.id }.distinct().size == state.scripts.size)
        state.scripts.forEach {
            require(UUID.fromString(it.id).toString() == it.id && it.sha256.matches(Regex("[a-f0-9]{64}")))
            validateCapabilities(it.capabilities)
        }
    }
    private fun hash(script: String) = MessageDigest.getInstance("SHA-256").digest(script.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    private fun validateCapabilities(caps: List<SourceCapability>) {
        require(caps.isNotEmpty() && caps.all { it.source in CustomSourceLimits.platforms && it.qualities.isNotEmpty() && it.qualities.all { q -> q in CustomSourceLimits.qualities } }) { "INVALID_CAPABILITY" }
    }
    @Synchronized fun snapshot(): CustomSourceRegistry = state.copy(scripts = state.scripts.map { row -> row.copy(capabilities = row.capabilities.map { it.copy(qualities = it.qualities.toList()) }) })
    private fun commit(next: CustomSourceRegistry) {
        val updated = next.copy(revision = state.revision + 1)
        val out = registryFile.startWrite()
        try { out.write(gson.toJson(updated).toByteArray(Charsets.UTF_8)); registryFile.finishWrite(out); state = updated }
        catch (e: Throwable) { registryFile.failWrite(out); throw e }
    }
    private fun row(id: String) = state.scripts.firstOrNull { it.id == id } ?: error("SCRIPT_NOT_FOUND")
    @Synchronized fun importValidated(script: String, caps: List<SourceCapability>, importUrl: String? = null, expectedRevision: Long? = null): CustomSourceRecord {
        require(expectedRevision == null || expectedRevision == state.revision) { "IMPORT_STALE" }
        require(script.toByteArray(Charsets.UTF_8).size <= CustomSourceLimits.MAX_SCRIPT_BYTES) { "SCRIPT_TOO_LARGE" }
        require(state.scripts.size < CustomSourceLimits.MAX_SCRIPTS) { "SCRIPT_LIMIT" }
        if(importUrl != null) { val uri = URI(importUrl); require(uri.scheme == "https" && uri.host != null && uri.userInfo == null) { "INVALID_IMPORT_URL" } }
        validateCapabilities(caps)
        val sha = hash(script)
        require(state.scripts.none { it.sha256 == sha }) { "DUPLICATE_SCRIPT" }
        val now = System.currentTimeMillis()
        val record = CustomSourceRecord(UUID.randomUUID().toString(), sha, LxProtocolAdapter.parseMetadata(script),
            priority = state.scripts.size, capabilities = caps.map { it.copy(qualities = it.qualities.toList()) }, importUrl = importUrl, importedAt = now, updatedAt = now)
        val dir = File(root, "scripts/${record.id}").apply { mkdirs() }
        val file = File(dir, "$sha.js")
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try { out.write(script.toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
        catch (e: Throwable) { atomic.failWrite(out); throw e }
        commit(state.copy(scripts = state.scripts + record))
        return snapshot().scripts.last()
    }
    @Synchronized fun configure(enabled: Boolean, mode: ProviderMode) = commit(state.copy(enabled = enabled, playbackMode = mode))
    @Synchronized fun configureDownload(mode: ProviderMode) = commit(state.copy(downloadMode = mode))
    @Synchronized fun setEnabled(id: String, enabled: Boolean) { row(id); commit(state.copy(scripts = state.scripts.map { if(it.id == id) it.copy(enabled = enabled) else it })) }
    @Synchronized fun reorder(ids: List<String>) {
        require(ids.size == state.scripts.size && ids.toSet() == state.scripts.map { it.id }.toSet()) { "INVALID_ORDER" }
        commit(state.copy(scripts = ids.mapIndexed { index, id -> row(id).copy(priority = index) }))
    }
    private fun readVersion(id: String, sha: String): String {
        require(UUID.fromString(id).toString() == id && sha.matches(Regex("[a-f0-9]{64}"))) { "INVALID_SCRIPT_IDENTITY" }
        val file = File(root, "scripts/$id/$sha.js")
        require(file.length() <= CustomSourceLimits.MAX_SCRIPT_BYTES) { "SCRIPT_TOO_LARGE" }
        val code = file.readText(Charsets.UTF_8)
        require(hash(code) == sha) { "SCRIPT_INTEGRITY" }
        return code
    }
    @Synchronized fun readCode(id: String): String = row(id).let { readVersion(it.id, it.sha256) }
    @Synchronized fun readPreviousCode(id: String): String = row(id).let { readVersion(it.id, it.previousSha256 ?: error("NO_PREVIOUS_VERSION")) }

    private fun testResultFile(id: String, sha: String) = AtomicFile(File(root, "scripts/$id/$sha.probe.json"))

    @Synchronized fun readTestResult(id: String, sha: String): CustomSourceTestSummary? {
        val record = state.scripts.firstOrNull { it.id == id && it.sha256 == sha } ?: return null
        return try {
            testResultFile(record.id, record.sha256).openRead().bufferedReader(Charsets.UTF_8).use { reader ->
                gson.fromJson(reader, CustomSourceTestSummary::class.java)?.takeIf { result ->
                    val sources = record.capabilities.map { it.source }.toSet()
                    if (result.error != null) {
                        result.error.isNotBlank() && result.platforms.isEmpty()
                    } else {
                        result.platforms.size == sources.size && result.platforms.map { it.source }.toSet() == sources &&
                            result.platforms.all { platform ->
                                platform.attempts.size in 1..2 && platform.attempts.all { it.elapsedMs >= 0L }
                            }
                    }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized fun writeTestResult(id: String, sha: String, result: CustomSourceTestSummary) {
        val record = state.scripts.firstOrNull { it.id == id && it.sha256 == sha } ?: return
        val file = testResultFile(record.id, record.sha256)
        val output = file.startWrite()
        try {
            output.write(gson.toJson(result).toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    private fun deleteVersion(id: String, sha: String) {
        File(root, "scripts/$id/$sha.js").delete()
        testResultFile(id, sha).delete()
    }

    @Synchronized fun updateValidated(id: String, script: String, caps: List<SourceCapability>, expectedRevision: Long, importUrl: String? = null): CustomSourceRecord {
        require(state.revision == expectedRevision) { "IMPORT_STALE" }
        require(script.toByteArray(Charsets.UTF_8).size <= CustomSourceLimits.MAX_SCRIPT_BYTES) { "SCRIPT_TOO_LARGE" }
        validateCapabilities(caps)
        val old = row(id); val sha = hash(script)
        if(importUrl != null) { val uri = URI(importUrl); require(uri.scheme == "https" && uri.host != null && uri.userInfo == null) { "INVALID_IMPORT_URL" } }
        require(state.scripts.none { it.sha256 == sha }) { "DUPLICATE_SCRIPT" }
        val updated = old.copy(sha256 = sha, previousSha256 = old.sha256, importUrl = importUrl ?: old.importUrl,
            metadata = LxProtocolAdapter.parseMetadata(script), capabilities = caps.map { it.copy(qualities = it.qualities.toList()) },
            updatedAt = System.currentTimeMillis())
        val atomic = AtomicFile(File(root, "scripts/$id/$sha.js"))
        val out = atomic.startWrite()
        try { out.write(script.toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
        catch (e: Throwable) { atomic.failWrite(out); throw e }
        commit(state.copy(scripts = state.scripts.map { if(it.id == id) updated else it }))
        old.previousSha256?.takeIf { it != sha && it.matches(Regex("[a-f0-9]{64}")) }?.let { deleteVersion(id, it) }
        return snapshot().scripts.first { it.id == id }
    }
    @Synchronized fun remove(id: String) {
        val old = row(id)
        commit(state.copy(scripts = state.scripts.filterNot { it.id == id }.mapIndexed { index, row -> row.copy(priority = index) }))
        listOfNotNull(old.sha256, old.previousSha256).filter { it.matches(Regex("[a-f0-9]{64}")) }.forEach { deleteVersion(id, it) }
    }
}
