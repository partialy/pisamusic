package cn.partialy.pm.conceptvip.contribution

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import com.google.gson.JsonObject
import java.util.UUID

internal data class ContributionOwner(val id:String,val generation:Long,val origin:String)
internal data class ConceptConsent(val id:String,val userid:String,val consentText:String,val expiresAt:Long,val updating:Boolean=false)
internal data class ConceptSubmission(val decision:String,val credentialId:String?,val submissionId:String?,val revision:Long?,val enabled:Boolean)
internal data class UpdateTarget(val credentialId:String,val revision:Long)
internal data class JournalEntry(val id:String,val localRevision:String,val consentVersion:String,val update:UpdateTarget?=null,val pendingSync:PendingSync?=null)
internal data class RenewalContext(val capture:RenewalCapture,val old:ConceptVipAccount)
internal sealed interface AutoRenewalPreflight {
    data object NotContributed : AutoRenewalPreflight
    data class Unverifiable(val reason: String) : AutoRenewalPreflight
    data class ServerOwned(val credentialId: String, val revision: Long) : AutoRenewalPreflight
    data object BlockedPending : AutoRenewalPreflight
    data class Ready(val context: RenewalContext) : AutoRenewalPreflight
}
internal interface SubmissionJournal {
    fun read(owner:ContributionOwner,uid:String):JournalEntry?
    fun replace(owner:ContributionOwner,uid:String,expected:String?,entry:JournalEntry):Boolean
    fun hasAnyContribution(uid:String):Boolean = false
    fun replaceIfUnchanged(owner:ContributionOwner,uid:String,expected:JournalEntry?,entry:JournalEntry):Boolean =
        read(owner,uid)==expected&&replace(owner,uid,expected?.id,entry)
}
internal class MissingSubmission:Exception()
private class MemoryJournal:SubmissionJournal{
    private val entries=mutableMapOf<Triple<String,String,String>,JournalEntry>()
    private fun key(o:ContributionOwner,u:String)=Triple(o.origin,o.id,u)
    override fun hasAnyContribution(uid:String)=synchronized(entries){entries.keys.any{it.third==uid}}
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
    private val put:suspend (ContributionOwner,String,JsonObject)->JsonObject={_,_,_->error("同步授权接口不可用")},
) {
    private data class Attempt(val owner:ContributionOwner,val revision:String,val version:String,val view:ConceptConsent,val previousId:String?,val update:UpdateTarget?,var busy:Boolean=false)
    private val attempts=mutableMapOf<String,Attempt>()
    private data class RevokeAttempt(val owner:ContributionOwner,val uid:String,val journalId:String,val credentialId:String,val revision:Long,val expiresAt:Long,val forEnable:Boolean=false,var consentVersion:String?=null,var consentText:String?=null,var busy:Boolean=false)
    private val revocations=mutableMapOf<String,RevokeAttempt>()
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
    suspend fun syncState(uid:String):ConceptSyncStateView?{
        val o=owner();account(uid)
        val previous=journal.read(o,uid)?:return null
        val prior=lookup(o,previous.id)
        val id=(if(prior?.decision=="approved")prior.credentialId else previous.update?.credentialId)?:return null
        val state=ConceptSyncStateParser.read(request(o,"/$id/sync-state",null),id)
        check(owner()==o&&journal.read(o,uid)?.id==previous.id){"账号或投稿状态已变更"}
        val now=clock()
        if(previous.pendingSync!=null&&!ConceptRenewal.canSync(state)&&!previous.pendingSync.blocked){
            journal.replaceIfUnchanged(o,uid,previous,previous.copy(pendingSync=previous.pendingSync.copy(blocked=true)))
        }
        synchronized(revocations){
            revocations.entries.removeAll{!it.value.busy&&it.value.expiresAt<=now}
            if(state.refreshOwner!="client"||state.loginMode!="client_login"){
                val enableTicket=if(state.enabled&&state.loginMode=="client_login"&&!state.autoSync&&state.refreshOwner=="server"){
                    check(revocations.size<20){"授权会话过多，请稍后重试"}
                    UUID.randomUUID().toString().also{t->
                        revocations[t]=RevokeAttempt(o,uid,previous.id,id,state.revision,now+300000,forEnable=true)
                    }
                }else null
                return ConceptSyncStateView(state,null,previous.pendingSync!=null,previous.pendingSync!=null,enableTicket)
            }
            check(revocations.size<20){"授权会话过多，请稍后重试"}
            val ticket=UUID.randomUUID().toString()
            revocations[ticket]=RevokeAttempt(o,uid,previous.id,id,state.revision,now+300000)
            return ConceptSyncStateView(state,ticket,previous.pendingSync!=null,previous.pendingSync!=null&&(!ConceptRenewal.canSync(state)||previous.pendingSync.blocked))
        }
    }
    fun cancelRevoke(id:String){synchronized(revocations){if(revocations[id]?.busy==false)revocations.remove(id)}}
    suspend fun prepareEnableSync(ticket:String):ConceptConsent{
        val r=synchronized(revocations){
            val r=revocations[ticket]
            check(r!=null&&r.forEnable&&!r.busy&&r.expiresAt>clock()&&owner()==r.owner){"同步授权会话已失效"}
            r.busy=true;r
        }
        try{
            val (version,text)=capability(request(r.owner,"/login/capabilities",null))
            check(owner()==r.owner&&journal.read(r.owner,r.uid)?.id==r.journalId){"账号或投稿状态已变更"}
            synchronized(revocations){
                r.consentVersion=version
                r.consentText=text
            }
            return ConceptConsent(ticket,r.uid,text,r.expiresAt,updating=false)
        }finally{synchronized(revocations){r.busy=false}}
    }
    suspend fun enableSync(ticket:String,accepted:Boolean):ConceptSyncState{
        val r=synchronized(revocations){
            val r=revocations[ticket]
            check(r!=null&&r.forEnable&&accepted&&!r.busy&&r.expiresAt>clock()){"同步授权会话已失效"}
            check(!r.consentVersion.isNullOrBlank()){"请先阅读并确认授权说明"}
            check(owner()==r.owner&&journal.read(r.owner,r.uid)?.id==r.journalId){"账号或投稿状态已变更"}
            r.busy=true;r
        }
        try{
            val body=JsonObject().apply{
                addProperty("expectedRevision",r.revision)
                addProperty("enabled",true)
                addProperty("consentVersion",requireNotNull(r.consentVersion))
                addProperty("consentAccepted",true)
            }
            val result=ConceptSyncStateParser.read(put(r.owner,"/${r.credentialId}/sync-consent",body),r.credentialId)
            check(result.autoSync&&result.refreshOwner=="client"){"开启本机自动同步未确认，请重新查询"}
            synchronized(revocations){revocations.remove(ticket)}
            return result
        }finally{synchronized(revocations){r.busy=false}}
    }
    suspend fun revokeSync(id:String,accepted:Boolean):ConceptSyncState{
        val r=synchronized(revocations){
            val r=revocations[id]
            check(r!=null&&!r.forEnable&&accepted&&!r.busy&&r.expiresAt>clock()){"撤销授权会话已失效"}
            check(owner()==r.owner&&journal.read(r.owner,r.uid)?.id==r.journalId){"账号或投稿状态已变更"}
            r.busy=true;r
        }
        try{
            val body=JsonObject().apply{addProperty("expectedRevision",r.revision);addProperty("enabled",false)}
            val result=ConceptSyncStateParser.read(put(r.owner,"/${r.credentialId}/sync-consent",body),r.credentialId)
            check(!result.autoSync&&result.refreshOwner=="server"){"撤销结果未确认，请重新查询"}
            val previous=journal.read(r.owner,r.uid)
            if(previous?.id==r.journalId&&previous.pendingSync!=null)journal.replaceIfUnchanged(r.owner,r.uid,previous,previous.copy(pendingSync=previous.pendingSync.copy(blocked=true)))
            synchronized(revocations){revocations.remove(id)}
            return result
        }finally{synchronized(revocations){r.busy=false}}
    }
    suspend fun beginRenewal(uid:String,ticket:String):RenewalContext{
        val r=synchronized(revocations){
            val r=revocations[ticket]
            check(r!=null&&r.uid==uid&&!r.busy&&r.expiresAt>clock()&&owner()==r.owner){"同步授权会话已失效"}
            r.busy=true;r
        }
        try{
            val previous=journal.read(r.owner,uid)
            check(previous?.id==r.journalId&&previous.pendingSync==null){"请先处理上一笔同步"}
            val old=account(uid)
            val state=ConceptSyncStateParser.read(request(r.owner,"/${r.credentialId}/sync-state",null),r.credentialId)
            check(state.revision==r.revision&&owner()==r.owner&&journal.read(r.owner,uid)?.id==r.journalId&&account(uid).credentialRevision==old.credentialRevision){"账号或授权状态已变更"}
            val capture=ConceptRenewal.capture(r.owner,old,r.journalId,state,clock())?:error("客户端同步未获授权")
            synchronized(revocations){revocations.remove(ticket)}
            return RenewalContext(capture,old)
        }finally{synchronized(revocations){r.busy=false}}
    }
    suspend fun finishRenewal(context:RenewalContext,committedRevision:String):String{
        val c=context.capture
        try{
            if(owner()!=c.owner)return "skipped"
            val current=account(c.uid)
            if(current.credentialRevision!=committedRevision)return "skipped"
            val pending=ConceptRenewal.pending(c,owner(),context.old,current,clock())?:return "unchanged"
            val previous=journal.read(c.owner,c.uid)
            if(previous?.id!=c.journalId||previous.pendingSync!=null)return "conflict"
            if(!journal.replaceIfUnchanged(c.owner,c.uid,previous,previous.copy(pendingSync=pending)))return "conflict"
            return sendPending(c.owner,c.uid,c.journalId,pending)
        }catch(c: kotlinx.coroutines.CancellationException){throw c}
        catch(_:Exception){return "unconfirmed"}
    }
    private fun blockPending(o:ContributionOwner,uid:String,journalId:String,p:PendingSync):String{
        val current=journal.read(o,uid)
        if(current?.id==journalId&&current.pendingSync?.key==p.key)journal.replaceIfUnchanged(o,uid,current,current.copy(pendingSync=p.copy(blocked=true)))
        return "conflict"
    }
    private suspend fun sendPending(o:ContributionOwner,uid:String,journalId:String,p:PendingSync):String{
        if(p.blocked)return "conflict"
        try{
            if(owner()!=o)return "skipped"
            val state=ConceptSyncStateParser.read(request(o,"/${p.credentialId}/sync-state",null),p.credentialId)
            if(!ConceptRenewal.canSync(state)||state.revision<p.expectedRevision||state.revision>p.expectedRevision+1)return blockPending(o,uid,journalId,p)
            val previous=journal.read(o,uid)
            if(owner()!=o||previous?.id!=journalId||previous.pendingSync!=p)return "conflict"
            val current=account(uid)
            if(current.credentialRevision!=p.localRevision)return blockPending(o,uid,journalId,p)
            ConceptRenewal.receipt(request(o,"/${p.credentialId}/sync",ConceptRenewal.body(p,current)),p)
            val latest=journal.read(o,uid)
            if(latest?.id==journalId&&latest.pendingSync==p)journal.replaceIfUnchanged(o,uid,latest,latest.copy(pendingSync=null))
            return "synced"
        }catch(c:kotlinx.coroutines.CancellationException){throw c}
        catch(_:SyncRejected){return blockPending(o,uid,journalId,p)}
        catch(_:Exception){return "unconfirmed"}
    }
    suspend fun retryRenewal(ticket:String):String{
        val r=synchronized(revocations){
            val r=revocations[ticket]
            check(r!=null&&!r.busy&&r.expiresAt>clock()&&owner()==r.owner){"同步授权会话已失效"}
            r.busy=true;r
        }
        try{
            val previous=journal.read(r.owner,r.uid)
            val pending=previous?.pendingSync
            if(previous?.id!=r.journalId||pending==null||pending.credentialId!=r.credentialId)return "conflict"
            return sendPending(r.owner,r.uid,r.journalId,pending)
        }finally{synchronized(revocations){r.busy=false;revocations.remove(ticket)}}
    }
    suspend fun retryPendingSyncIfAny(uid:String):String?{
        val o=try{owner()}catch(_:Exception){return null}
        val previous=runCatching{journal.read(o,uid)}.getOrNull()?:return null
        val pending=previous.pendingSync?:return null
        if(pending.blocked)return "conflict"
        return sendPending(o,uid,previous.id,pending)
    }
    suspend fun beginAutoRenewal(uid:String):AutoRenewalPreflight{
        if(!journal.hasAnyContribution(uid))return AutoRenewalPreflight.NotContributed
        val o=try{owner()}catch(e:Exception){return AutoRenewalPreflight.Unverifiable(e.message?:"未登录 Pisa Music")}
        val previous=try{journal.read(o,uid)}catch(e:Exception){return AutoRenewalPreflight.Unverifiable(e.message?:"无法读取本地投稿记录")}
            ?:return AutoRenewalPreflight.Unverifiable("当前 Pisa 账号未关联此投稿，保守避让")
        val pending=previous.pendingSync
        if(pending!=null){
            if(pending.blocked)return AutoRenewalPreflight.BlockedPending
            val retried=sendPending(o,uid,previous.id,pending)
            if(retried!="synced")return AutoRenewalPreflight.BlockedPending
        }
        val prior=try{lookup(o,previous.id)}catch(e:Exception){return AutoRenewalPreflight.Unverifiable(e.message?:"无法查询投稿状态")}
        val id=(if(prior?.decision=="approved")prior.credentialId else previous.update?.credentialId)
            ?:return AutoRenewalPreflight.Unverifiable("未找到已审核凭据")
        val state=try{ConceptSyncStateParser.read(request(o,"/$id/sync-state",null),id)}
            catch(e:Exception){return AutoRenewalPreflight.Unverifiable(e.message?:"无法查询同步状态")}
        if(!ConceptRenewal.canSync(state))return AutoRenewalPreflight.ServerOwned(id,state.revision)
        val old=account(uid)
        val capture=ConceptRenewal.capture(o,old,previous.id,state,clock())
            ?:return AutoRenewalPreflight.Unverifiable("设备未绑定或同步条件未满足")
        return AutoRenewalPreflight.Ready(RenewalContext(capture,old))
    }
    suspend fun prepare(uid:String,reauthorize:Boolean=false):ConceptConsent {
        val o=owner();val a=account(uid)
        check(!a.dfid.isNullOrBlank()){"请先绑定设备"}
        val (version,text)=capability(request(o,"/login/capabilities",null))
        val previous=journal.read(o,uid)
        check(previous?.pendingSync==null||previous.pendingSync.blocked){"上一笔凭据同步尚未确认，请先查询或撤销同步授权"}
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
            check(old?.pendingSync==null||old.pendingSync.blocked){"上一笔凭据同步尚未确认"}
            val entry=JournalEntry(id,a.revision,a.version,a.update)
            if(old?.id==id){
                check(old.localRevision==a.revision&&old.consentVersion==a.version&&old.update==a.update){"原投稿凭据已变更"}
            }else{
                check(old?.id==a.previousId&&journal.replaceIfUnchanged(a.owner,a.view.userid,old,entry)){"投稿状态已变更，请重新查询"}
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
