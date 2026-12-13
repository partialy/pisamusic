package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.contribution.*
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ConceptRenewalTest {
    private fun json(s:String)=JsonParser.parseString(s).asJsonObject
    private val owner=ContributionOwner("pisa",1,"https://example.test")
    private val initial=ConceptVipAccount("123","fixture-old","fixture-dfid",credentialRevision="r1")
    private fun server(revision:Int=7,active:Boolean=true)=json("""{"credentialId":"original","source":"kg-lite","revision":$revision,"enabled":true,"autoSync":$active,"refreshOwner":"${if(active)"client" else "server"}","authorization":{"loginMode":"client_login"}}""")
    private inner class Fixture {
        var actor=owner
        var current=initial
        var state=server()
        var behavior="success"
        var entry:JournalEntry?=null
        val posts=mutableListOf<JsonObject>()
        val revocations=mutableListOf<JsonObject>()
        val journal=object:SubmissionJournal{
            override fun hasAnyContribution(uid:String)=entry!=null
            override fun read(owner:ContributionOwner,uid:String)=entry
            override fun replace(owner:ContributionOwner,uid:String,expected:String?,entry:JournalEntry):Boolean{
                if(this@Fixture.entry?.id!=expected)return false
                this@Fixture.entry=entry;return true
            }
        }
        val f=ConceptContributionFlow({actor},{current},{_,path,body->
            when{
                path=="/login/capabilities" -> json("""{"sources":[{"source":"kg-lite","clientLogin":true}],"consentVersion":"v1","consentText":"fixture"}""")
                path.startsWith("/submissions/")||path=="/contribute" -> json("""{"decision":"approved","credentialId":"original","revision":7,"enabled":true}""")
                path.endsWith("/sync-state") -> state
                path.endsWith("/sync") -> {
                    posts.add(requireNotNull(body).deepCopy())
                    if(behavior=="reject")throw SyncRejected()
                    val nextRev=body.get("expectedRevision").asInt+1
                    state=server(nextRev)
                    if(behavior=="lost")error("response lost")
                    state.deepCopy().apply{addProperty("appliedRevision",nextRev);addProperty("replayed",posts.size>1)}
                }
                else -> error("unexpected route")
            }
        },{100},journal,{_,_,body->
            revocations.add(body.deepCopy())
            val enabled=body.get("enabled")?.asBoolean==true
            state=server(state.get("revision").asInt+1,enabled)
            state
        })
        suspend fun submit(){val c=f.prepare("123");f.submit(c.id,true)}
        fun renew(){current=current.copy(token="fixture-new",credentialRevision="r2")}
    }
    @Test fun captureRequiresSameAccountAndDevice(){
        assertNull(ConceptRenewal.capture(owner,initial,"j",ConceptSyncStateParser.read(server(7,false),"original"),100))
        val c=ConceptRenewal.capture(owner,initial,"j",ConceptSyncStateParser.read(server(),"original"),100)!!
        assertNull(ConceptRenewal.pending(c,owner,initial,initial.copy(token="new",dfid="different-dfid",credentialRevision="r2"),100))
        assertNull(ConceptRenewal.pending(c,owner,initial,initial.copy(credentialRevision="r2"),100))
        val a=initial.copy(token="new",credentialRevision="r2")
        val p=ConceptRenewal.pending(c,owner,initial,a,100)!!
        assertEquals(7L,p.expectedRevision)
        assertTrue(ConceptRenewal.body(p,a)["cookie"].asString.contains("token=new"))
        assertTrue(runCatching{ConceptRenewal.body(p,a.copy(token="different"))}.isFailure)
    }
    @Test fun retryUsesOriginalVersionAndKey()=runBlocking{
        val x=Fixture();x.submit();val v=x.f.syncState("123")!!
        val c=x.f.beginRenewal("123",v.revokeTicket!!)
        x.renew();x.behavior="lost"
        assertEquals("unconfirmed",x.f.finishRenewal(c,"r2"))
        assertEquals(7L,x.entry?.pendingSync?.expectedRevision)
        assertFalse(x.entry.toString().contains("fixture-new"))
        val next=x.f.syncState("123")!!;assertTrue(next.pendingSync)
        x.behavior="success"
        assertEquals("synced",x.f.retryRenewal(next.revokeTicket!!))
        assertEquals(x.posts[0],x.posts[1]);assertNull(x.entry?.pendingSync)
    }
    @Test fun rejectedSyncStopsReplay()=runBlocking{
        val x=Fixture();x.submit();val v=x.f.syncState("123")!!
        val c=x.f.beginRenewal("123",v.revokeTicket!!)
        x.renew();x.behavior="reject"
        assertEquals("conflict",x.f.finishRenewal(c,"r2"))
        val next=x.f.syncState("123")!!;assertTrue(next.pendingConflict)
        assertEquals("conflict",x.f.retryRenewal(next.revokeTicket!!));assertEquals(1,x.posts.size)
    }
    @Test fun accountSwitchDoesNotUpload()=runBlocking{
        val x=Fixture();x.submit();val v=x.f.syncState("123")!!
        val c=x.f.beginRenewal("123",v.revokeTicket!!)
        x.renew();x.actor=owner.copy(generation=2)
        assertEquals("skipped",x.f.finishRenewal(c,"r2"));assertTrue(x.posts.isEmpty())
    }
    @Test fun revokeRequiresExplicitConsentAndVersion()=runBlocking{
        val x=Fixture();x.submit();val v=x.f.syncState("123")!!
        assertTrue(runCatching{x.f.revokeSync(v.revokeTicket!!,false)}.isFailure)
        assertTrue(x.revocations.isEmpty())
        assertFalse(x.f.revokeSync(v.revokeTicket!!,true).autoSync)
        assertEquals(json("""{"expectedRevision":7,"enabled":false}"""),x.revocations.single())
        assertNull(x.f.syncState("123")?.revokeTicket)
    }
    @Test fun externalRevocationBlocksPendingSync()=runBlocking{
        val x=Fixture();x.submit();val v=x.f.syncState("123")!!
        val c=x.f.beginRenewal("123",v.revokeTicket!!)
        x.renew();x.behavior="lost"
        assertEquals("unconfirmed",x.f.finishRenewal(c,"r2"))
        x.state=server(9,false)
        val next=x.f.syncState("123")!!
        assertTrue(next.pendingConflict);assertNull(next.revokeTicket)
        assertTrue(x.entry?.pendingSync?.blocked==true)
        assertTrue(x.f.prepare("123",true).updating)
        assertEquals(1,x.posts.size)
    }
    @Test fun staleSnapshotCannotStartRenewal()=runBlocking{
        val x=Fixture();x.submit();val v=x.f.syncState("123")!!
        x.state=server(8)
        assertTrue(runCatching{x.f.beginRenewal("123",v.revokeTicket!!)}.isFailure)
        assertTrue(x.posts.isEmpty())
    }
    @Test fun enableSyncConsentAndAutoRenewalAvoidance()=runBlocking{
        val x=Fixture()
        assertTrue(x.f.beginAutoRenewal("123") is AutoRenewalPreflight.NotContributed)
        x.submit()
        x.state=server(7,false)
        assertTrue(x.f.beginAutoRenewal("123") is AutoRenewalPreflight.ServerOwned)

        val v=x.f.syncState("123")!!
        val enableTicket=v.enableTicket!!
        val consent=x.f.prepareEnableSync(enableTicket)
        assertEquals("fixture",consent.consentText)
        val updated=x.f.enableSync(enableTicket,true)
        assertTrue(updated.autoSync)
        assertEquals("client",updated.refreshOwner)

        val preflight=x.f.beginAutoRenewal("123")
        assertTrue(preflight is AutoRenewalPreflight.Ready)
        val ctx=(preflight as AutoRenewalPreflight.Ready).context
        x.renew()
        assertEquals("synced",x.f.finishRenewal(ctx,"r2"))
    }
}
