package cn.partialy.pm.conceptvip.contribution

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import com.google.gson.JsonObject
import java.util.UUID

internal data class ContributionOwner(val id:String,val generation:Long,val origin:String)
internal data class ConceptConsent(val id:String,val userid:String,val consentText:String,val expiresAt:Long,val updating:Boolean=false)
internal data class ConceptSubmission(val decision:String,val credentialId:String?,val submissionId:String?,val revision:Long?,val enabled:Boolean)
internal data class UpdateTarget(val credentialId:String,val revision:Long)
internal data class JournalEntry(val id:String,val localRevision:String,val consentVersion:String,val update:UpdateTarget?=null)
internal interface SubmissionJournal {
    fun read(owner:ContributionOwner,uid:String):JournalEntry?
    fun replace(owner:ContributionOwner,uid:String,expected:String?,entry:JournalEntry):Boolean
}
internal class MissingSubmission:Exception()
private class MemoryJournal:SubmissionJournal{
    private val entries=mutableMapOf<Triple<String,String,String>,JournalEntry>()
    private fun key(o:ContributionOwner,u:String)=Triple(o.origin,o.id,u)
    override fun read(owner:ContributionOwner,uid:String)=synchronized(entries){entries[key(owner,uid)]}
    override fun replace(owner:ContributionOwner,uid:String,expected:String?,entry:JournalEntry)=synchronized(entries){
        val k=key(owner,uid)
        if(entries[k]?.id!=expected)return@synchronized false
        entries[k]=entry
        true
    }
}
internal class ConceptContributionFlow(
    private val owner:()->ContributionOwner,
    private val account:(String)->ConceptVipAccount,
    private val request:suspend (ContributionOwner,String,JsonObject?)->JsonObject,
    private val clock:()->Long=System::currentTimeMillis,
    private val journal:SubmissionJournal=MemoryJournal(),
) {
    private data class Attempt(val owner:ContributionOwner,val revision:String,val version:String,val view:ConceptConsent,val previousId:String?,val update:UpdateTarget?,var busy:Boolean=false)
    private val attempts=mutableMapOf<String,Attempt>()
    private fun string(o:JsonObject,key:String):String? = o.get(key)?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isString}?.asString
    private fun flag(o:JsonObject,key:String):Boolean = o.get(key)?.let{it.isJsonPrimitive&&it.asJsonPrimitive.isBoolean&&it.asBoolean}==true
    private fun capability(raw:JsonObject):Pair<String,String> {
        val allowed=raw.get("sources")?.takeIf{it.isJsonArray}?.asJsonArray?.any{
            it.isJsonObject&&string(it.asJsonObject,"source")=="kg-lite"&&flag(it.asJsonObject,"clientLogin")
        }==true
        check(allowed){"客户端投稿暂未开放"}
        val version=string(raw,"consentVersion")
        val text=string(raw,"consentText")
        check(!version.isNullOrBlank()&&version.length<=256&&!text.isNullOrBlank()){"授权说明不可用"}
        return version to text
    }
    private fun view(raw:JsonObject):ConceptSubmission {
        val decision=string(raw,"decision")
        check(decision in setOf("approved","pending","rejected","expired","no_vip")){"投稿结果未确认"}
        fun safeId(key:String)=string(raw,key)?.takeIf{it.matches(Regex("[a-zA-Z0-9_-]{1,64}"))}
        val revision=raw.get("revision")?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isNumber}?.let{
            runCatching{it.asBigDecimal.longValueExact()}.getOrNull()?.takeIf{n->n in 1..9007199254740991L}
        }
        return ConceptSubmission(requireNotNull(decision),safeId("credentialId"),safeId("submissionId"),revision,flag(raw,"enabled"))
    }
    private fun checked(a:Attempt):ConceptVipAccount {
        check(owner()==a.owner&&clock()<a.view.expiresAt){"授权会话已失效，请重新确认"}
        val current=account(a.view.userid)
        check(current.credentialRevision==a.revision&&!current.dfid.isNullOrBlank()){"本地账号已变更，请重新确认"}
        return current
    }
    private suspend fun lookup(o:ContributionOwner,id:String):ConceptSubmission?{
        check(id.matches(Regex("[a-f0-9-]{36}"))){"本地投稿编号无效"}
        return try{view(request(o,"/submissions/$id",null))}catch(_:MissingSubmission){null}
    }
    suspend fun status(uid:String):ConceptSubmission?{
        val o=owner();account(uid)
        val previous=journal.read(o,uid)?:return null
        return lookup(o,previous.id)?:ConceptSubmission("unknown",null,null,null,false)
    }
    suspend fun prepare(uid:String,reauthorize:Boolean=false):ConceptConsent {
        val o=owner();val a=account(uid)
        check(!a.dfid.isNullOrBlank()){"请先绑定设备"}
        val (version,text)=capability(request(o,"/login/capabilities",null))
        val previous=journal.read(o,uid)
        var id=UUID.randomUUID().toString()
        var update:UpdateTarget?=null
        if(previous!=null){
            val prior=lookup(o,previous.id)
            check(prior?.decision!="pending"){"已有待审投稿，请查询状态"}
            if(prior?.decision=="approved"){
                check(reauthorize){"已有投稿，请选择重新授权"}
                val targetId=prior.credentialId ?: error("无法确认原凭据")
                val revision=prior.revision ?: error("无法确认原凭据版本")
                update=UpdateTarget(targetId,revision)
            }else if(prior==null){
                check(previous.localRevision==a.credentialRevision&&previous.consentVersion==version){"上一笔投稿尚未确认且凭据或授权已变更，请到萤火计划核对"}
                id=previous.id
                update=previous.update
            }else if(reauthorize){
                error("请在萤火计划核对已有账号后重新授权")
            }
        }else if(reauthorize){error("当前设备暂无关联投稿")}
        check(o==owner()&&account(uid).credentialRevision==a.credentialRevision){"账号已变更"}
        val view=ConceptConsent(id,uid,text,clock()+300000,update!=null)
        synchronized(attempts){
            attempts.entries.removeAll{it.value.view.expiresAt<=clock()&&!it.value.busy}
            check(attempts.size<20&&attempts[id]?.busy!=true){"授权会话过多或正在提交"}
            attempts[id]=Attempt(o,a.credentialRevision,version,view,previous?.id,update)
        }
        return view
    }
    fun cancel(id:String){synchronized(attempts){if(attempts[id]?.busy==false)attempts.remove(id)}}
    suspend fun submit(id:String,accepted:Boolean):ConceptSubmission {
        val a=synchronized(attempts){
            val a=attempts[id]
            check(a!=null&&accepted&&!a.busy){"请明确确认授权"}
            a.busy=true;a
        }
        try{
            checked(a)
            val (version,text)=capability(request(a.owner,"/login/capabilities",null))
            check(version==a.version&&text==a.view.consentText){"授权说明已更新，请重新确认"}
            val current=checked(a)
            val old=journal.read(a.owner,a.view.userid)
            val entry=JournalEntry(id,a.revision,a.version,a.update)
            if(old?.id==id){
                check(old.localRevision==a.revision&&old.consentVersion==a.version&&old.update==a.update){"原投稿凭据已变更"}
            }else{
                check(old?.id==a.previousId&&journal.replace(a.owner,a.view.userid,a.previousId,entry)){"投稿状态已变更，请重新查询"}
            }
            val body=JsonObject().apply{
                addProperty("source","kg-lite");addProperty("loginMode","client_login");addProperty("submissionSource","pm")
                addProperty("cookie",ConceptVipCookie.build(current));addProperty("idempotencyKey",id)
                addProperty("consentVersion",a.version);addProperty("consentAccepted",true);addProperty("autoSync",false)
                a.update?.let{addProperty("updateCredentialId",it.credentialId);addProperty("expectedRevision",it.revision)}
            }
            val result=view(request(a.owner,"/contribute",body))
            synchronized(attempts){attempts.remove(id)}
            return result
        }finally{synchronized(attempts){a.busy=false}}
    }
}
