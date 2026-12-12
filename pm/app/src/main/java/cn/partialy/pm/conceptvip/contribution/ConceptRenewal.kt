package cn.partialy.pm.conceptvip.contribution

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import com.google.gson.JsonObject
import java.security.MessageDigest
import java.util.UUID

internal data class RenewalCapture(val owner:ContributionOwner,val uid:String,val journalId:String,
    val credentialId:String,val revision:Long,val localRevision:String,val dfid:String,val oldHash:String,val expiresAt:Long)
internal data class PendingSync(val key:String,val credentialId:String,val expectedRevision:Long,val localRevision:String,val cookieHash:String,val blocked:Boolean=false)
internal class SyncRejected:Exception()
internal object ConceptRenewal{
    private fun hash(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
    fun canSync(s:ConceptSyncState)=s.enabled&&s.autoSync&&s.refreshOwner=="client"&&s.loginMode=="client_login"
    fun capture(o:ContributionOwner,a:ConceptVipAccount,journalId:String,s:ConceptSyncState,now:Long):RenewalCapture?{
        val dfid=a.dfid?.takeIf{it.isNotBlank()}?:return null
        if(!canSync(s))return null
        return RenewalCapture(o,a.userid,journalId,s.credentialId,s.revision,a.credentialRevision,dfid,hash(ConceptVipCookie.build(a)),now+300000)
    }
    fun pending(c:RenewalCapture,o:ContributionOwner,old:ConceptVipAccount,renewed:ConceptVipAccount,now:Long):PendingSync?{
        if(c.owner!=o||now>=c.expiresAt||old.userid!=c.uid||renewed.userid!=c.uid||old.credentialRevision!=c.localRevision||
            renewed.credentialRevision==c.localRevision||old.dfid!=c.dfid||renewed.dfid!=c.dfid||hash(ConceptVipCookie.build(old))!=c.oldHash)return null
        val cookieHash=hash(ConceptVipCookie.build(renewed))
        if(cookieHash==c.oldHash)return null
        return PendingSync(UUID.randomUUID().toString(),c.credentialId,c.revision,renewed.credentialRevision,cookieHash)
    }
    fun body(p:PendingSync,a:ConceptVipAccount):JsonObject{
        check(a.credentialRevision==p.localRevision&&!a.dfid.isNullOrBlank()){"本地凭据已变更，停止重试"}
        val cookie=ConceptVipCookie.build(a)
        check(hash(cookie)==p.cookieHash){"本地凭据已变更，停止重试"}
        return JsonObject().apply{addProperty("expectedRevision",p.expectedRevision);addProperty("idempotencyKey",p.key);addProperty("cookie",cookie)}
    }
    fun receipt(raw:JsonObject,p:PendingSync):ConceptSyncState{
        val s=ConceptSyncStateParser.read(raw,p.credentialId)
        val applied=raw.get("appliedRevision")?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isNumber}?.let{runCatching{it.asBigDecimal.longValueExact()}.getOrNull()}
        check(applied==p.expectedRevision+1&&raw.get("replayed")?.let{it.isJsonPrimitive&&it.asJsonPrimitive.isBoolean}==true&&s.revision>=requireNotNull(applied)){"同步回执未确认"}
        return s
    }
}
