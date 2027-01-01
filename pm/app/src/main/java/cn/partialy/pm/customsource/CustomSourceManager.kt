package cn.partialy.pm.customsource
import cn.partialy.pm.customsource.model.*
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import cn.partialy.pm.customsource.storage.CustomSourceStore
import cn.partialy.pm.customsource.bridge.ScriptHttpBridge
import cn.partialy.pm.customsource.security.ScriptNetworkPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.UUID

data class ScriptImportPreview(val token: String, val metadata: ScriptMetadata, val sha256: String, val bytes: Int)
fun interface ScriptValidator { suspend fun validate(script: String): List<SourceCapability> }

/** 可信宿主的管理接口；预览不执行脚本，文件通过宿主选择器的输入流传入。 */
class CustomSourceManager(private val store: CustomSourceStore, private val validator: ScriptValidator, private val http: ScriptHttpBridge = ScriptHttpBridge(), private val onRegistryChanged:(CustomSourceRegistry,CustomSourceRegistry)->Unit={_,_->}) {
    private data class Pending(val script: String, val expires: Long, val revision: Long, val updateId: String? = null, val importUrl: String?=null)
    private val pending = mutableMapOf<String, Pending>()
    private val importLock = Mutex()
    private val mutableRegistry=MutableStateFlow(store.snapshot())
    val registry=mutableRegistry.asStateFlow()
    @Synchronized private fun publish(){ val latest=store.snapshot();val previous=mutableRegistry.value;if(previous.revision<latest.revision){mutableRegistry.value=latest;onRegistryChanged(previous,latest)} }
    fun snapshot() = store.snapshot()
    fun configure(enabled: Boolean, mode: ProviderMode) = store.configure(enabled, mode).also{publish()}
    fun configureDownload(mode: ProviderMode) = store.configureDownload(mode).also{publish()}
    fun setEnabled(id: String, enabled: Boolean) = store.setEnabled(id, enabled).also{publish()}
    fun reorder(ids: List<String>) = store.reorder(ids).also{publish()}
    fun delete(id: String) = store.remove(id).also{publish()}
    fun readCode(id: String) = store.readCode(id)
    fun preview(script: String, updateId: String? = null): ScriptImportPreview = previewWithOrigin(script,updateId)
    @Synchronized private fun previewWithOrigin(script: String, updateId: String? = null, importUrl:String?=null): ScriptImportPreview {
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
        pending[token] = Pending(script, now + 120000, snapshot.revision, updateId, importUrl)
        return ScriptImportPreview(token, metadata, sha, bytes.size)
    }
    private suspend fun readPreview(block:suspend ()->ScriptImportPreview):ScriptImportPreview {
        check(importLock.tryLock()) { "IMPORT_BUSY" }
        try{return block()}finally{importLock.unlock()}
    }
    suspend fun previewFile(open:()->InputStream,updateId:String?=null):ScriptImportPreview = readPreview {
        val script=withContext(Dispatchers.IO){
            open().use { stream ->
                val output=ByteArrayOutputStream();val buffer=ByteArray(8192)
                while(true){
                    currentCoroutineContext().ensureActive()
                    val count=stream.read(buffer);if(count<0)break
                    require(output.size()+count<=CustomSourceLimits.MAX_SCRIPT_BYTES) { "SCRIPT_TOO_LARGE" }
                    output.write(buffer,0,count)
                }
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(output.toByteArray())).toString()
            }
        }
        previewWithOrigin(script,updateId)
    }
    suspend fun previewUrl(raw:String,updateId:String?=null):ScriptImportPreview=readPreview {
        val url=ScriptNetworkPolicy.parseUrl(raw,true).toString()
        val response=try { http.request(url,httpsOnly=true) }
        catch(e:IllegalStateException) { if(e.message=="HTTP_TIMEOUT") error("IMPORT_TIMEOUT");throw e }
        require(response.statusCode==200) { "IMPORT_HTTP_ERROR:${response.statusCode}" }
        val script=response.body as? String ?: error("IMPORT_HTTP_ERROR")
        currentCoroutineContext().ensureActive()
        previewWithOrigin(script,updateId,url)
    }
    suspend fun checkUpdate(id:String):ScriptImportPreview {
        val url=store.snapshot().scripts.firstOrNull{it.id==id}?.importUrl ?: error("NO_UPDATE_URL")
        return previewUrl(url,id)
    }
    fun previewRollback(id: String) = preview(store.readPreviousCode(id), id)
    @Synchronized fun cancel(token: String) { pending.remove(token) }
    private fun take(token: String): Pending = synchronized(this) { pending.remove(token) ?: error("IMPORT_EXPIRED") }
    suspend fun confirmImport(token: String, onImported: (CustomSourceRecord) -> Unit): CustomSourceRecord {
        val p = take(token)
        require(p.expires > System.currentTimeMillis()) { "IMPORT_EXPIRED" }
        require(p.revision == store.snapshot().revision) { "IMPORT_STALE" }
        val caps = validator.validate(p.script)
        currentCoroutineContext().ensureActive()
        require(p.revision == store.snapshot().revision) { "IMPORT_STALE" }
        return withContext(Dispatchers.IO){
            (if(p.updateId != null) store.updateValidated(p.updateId,p.script,caps,p.revision,p.importUrl)
            else store.importValidated(p.script,caps,importUrl=p.importUrl,expectedRevision=p.revision)).also { record ->
                publish()
                if (p.updateId == null) onImported(record)
            }
        }
    }
}
