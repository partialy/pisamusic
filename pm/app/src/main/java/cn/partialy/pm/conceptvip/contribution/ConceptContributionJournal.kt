package cn.partialy.pm.conceptvip.contribution

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

/** Stores only opaque submission IDs and version metadata, scoped by origin/user/local account. */
internal class ConceptContributionJournal(context:Context):SubmissionJournal {
    private val dir=File(context.applicationContext.noBackupFilesDir,"concept-vip-contributions").apply{mkdirs()}
    private val indexFile=AtomicFile(File(dir,"contributed-uids.json"))
    private val gson=Gson()
    private fun target(owner:ContributionOwner,uid:String):AtomicFile{
        val scope=gson.toJson(listOf(owner.origin,owner.id,uid))
        val key=MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
        return AtomicFile(File(dir,"$key.json"))
    }
    private fun readIndexedUids():Set<String>{
        val bytes=try{indexFile.readFully()}catch(_:FileNotFoundException){return emptySet()}
        return runCatching{
            gson.fromJson(bytes.toString(Charsets.UTF_8),Array<String>::class.java)?.toSet().orEmpty()
        }.getOrDefault(emptySet())
    }
    private fun recordUid(uid:String){
        val current=readIndexedUids()
        if(uid in current)return
        val next=(current+uid).toTypedArray()
        val stream=indexFile.startWrite()
        try{stream.write(gson.toJson(next).toByteArray(Charsets.UTF_8));indexFile.finishWrite(stream)}
        catch(e:Exception){indexFile.failWrite(stream);throw e}
    }
    override fun hasAnyContribution(uid:String):Boolean=synchronized(LOCK){uid in readIndexedUids()}
    override fun read(owner:ContributionOwner,uid:String):JournalEntry?=synchronized(LOCK){
        val file=target(owner,uid)
        val bytes=try{file.readFully()}catch(e:FileNotFoundException){
            if(file.baseFile.exists()||File(file.baseFile.path+".bak").exists())throw e
            return@synchronized null
        }
        val entry=runCatching{gson.fromJson(bytes.toString(Charsets.UTF_8),JournalEntry::class.java)}.getOrNull()
        check(entry!=null&&runCatching{entry.id.matches(Regex("[a-f0-9-]{36}"))&&entry.localRevision.length in 1..128&&entry.consentVersion.length in 1..256&&(entry.update?.let{it.credentialId.matches(Regex("[a-zA-Z0-9_-]{1,64}"))&&it.revision in 1..9007199254740991L}?:true)&&(entry.pendingSync?.let{it.key.matches(Regex("[a-f0-9-]{36}"))&&it.credentialId.matches(Regex("[a-zA-Z0-9_-]{1,64}"))&&it.expectedRevision in 1..9007199254740991L&&it.localRevision.length in 1..128&&it.cookieHash.matches(Regex("[a-f0-9]{64}"))}?:true)}.getOrDefault(false)){"本地投稿记录无法读取，请先到萤火计划核对"}
        runCatching{recordUid(uid)}
        entry
    }
    override fun replace(owner:ContributionOwner,uid:String,expected:String?,entry:JournalEntry):Boolean=synchronized(LOCK){
        if(read(owner,uid)?.id!=expected)return@synchronized false
        val file=target(owner,uid)
        val stream=file.startWrite()
        try{stream.write(gson.toJson(entry).toByteArray(Charsets.UTF_8));file.finishWrite(stream)}
        catch(e:Exception){file.failWrite(stream);throw e}
        runCatching{recordUid(uid)}
        true
    }
    override fun replaceIfUnchanged(owner:ContributionOwner,uid:String,expected:JournalEntry?,entry:JournalEntry):Boolean=synchronized(LOCK){
        if(read(owner,uid)!=expected)return@synchronized false
        replace(owner,uid,expected?.id,entry)
    }
    companion object{private val LOCK=Any()}
}
