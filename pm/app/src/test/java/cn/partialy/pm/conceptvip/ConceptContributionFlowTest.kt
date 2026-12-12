package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.contribution.*
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ConceptContributionFlowTest {
    private val cap=JsonParser.parseString("""{"sources":[{"source":"kg-lite","clientLogin":true}],"consentVersion":"v1","consentText":"fixture consent"}""").asJsonObject
    private class Fixture(val cap:JsonObject){
        var owner=ContributionOwner("pisa",1,"https://example.test")
        var account=ConceptVipAccount("123","fixture-token","fixture-dfid",credentialRevision="r1")
        var capability=cap
        val calls=mutableListOf<Pair<String,JsonObject?>>()
        val flow=ConceptContributionFlow({owner},{account},{_,path,body->
            calls.add(path to body)
            if(path=="/login/capabilities")capability else JsonParser.parseString("""{"decision":"approved","credentialId":"test-id","enabled":true,"revision":1,"token":"must-not-leak"}""").asJsonObject
        },{100})
    }
    @Test fun explicitConsent()=runBlocking{
        val f=Fixture(cap);val v=f.flow.prepare("123")
        assertEquals(1,f.calls.size)
        assertFalse(v.toString().contains("fixture-token"))
        assertTrue(runCatching{f.flow.submit(v.id,false)}.isFailure)
        val result=f.flow.submit(v.id,true)
        assertEquals("approved",result.decision);assertEquals(1L,result.revision)
        assertFalse(result.toString().contains("must-not-leak"))
        val body=f.calls.last().second!!
        assertEquals(v.id,body["idempotencyKey"].asString)
        assertFalse(body["autoSync"].asBoolean)
    }
    @Test fun rejectsChangedOwnerOrLocalRevision()=runBlocking{
        for(change in 0..1){
            val f=Fixture(cap);val v=f.flow.prepare("123")
            if(change==0)f.owner=f.owner.copy(id="other") else f.account=f.account.copy(credentialRevision="r2")
            assertTrue(runCatching{f.flow.submit(v.id,true)}.isFailure);assertEquals(1,f.calls.size)
        }
    }
    @Test fun lostResponseUsesOriginalRequest()=runBlocking{
        val owner=ContributionOwner("pisa",1,"https://example.test")
        val account=ConceptVipAccount("123","fixture-token","fixture-dfid",credentialRevision="r1")
        var confirmed=false
        var posted=0
        val flow=ConceptContributionFlow({owner},{account},{_,path,_->
            when {
                path=="/login/capabilities" -> cap
                path.startsWith("/submissions/") -> {
                    if(!confirmed)throw MissingSubmission()
                    JsonParser.parseString("""{"decision":"pending","submissionId":"fixture-submission","enabled":false}""").asJsonObject
                }
                else -> {posted++;error("lost response")}
            }
        },{100})
        val first=flow.prepare("123")
        assertTrue(runCatching{flow.submit(first.id,true)}.isFailure)
        assertEquals("unknown",flow.status("123")?.decision)
        assertEquals(first.id,flow.prepare("123").id)
        confirmed=true
        assertEquals("pending",flow.status("123")?.decision)
        assertTrue(runCatching{flow.prepare("123")}.isFailure)
        assertEquals(1,posted)
    }
    @Test fun reauthorizationPreservesOriginalTargetAndRevision()=runBlocking{
        val owner=ContributionOwner("pisa",1,"https://example.test")
        val account=ConceptVipAccount("123","fixture-token","fixture-dfid",credentialRevision="r1")
        var firstId=""
        val bodies=mutableListOf<JsonObject>()
        val approved=JsonParser.parseString("""{"decision":"approved","credentialId":"original","revision":7,"enabled":true}""").asJsonObject
        val flow=ConceptContributionFlow({owner},{account},{_,path,body->
            when {
                path=="/login/capabilities" -> cap
                path.startsWith("/submissions/") -> if(path.endsWith(firstId))approved else throw MissingSubmission()
                else -> {bodies.add(requireNotNull(body));if(bodies.size==1)approved else error("lost response")}
            }
        },{100})
        val first=flow.prepare("123");firstId=first.id;flow.submit(first.id,true)
        assertTrue(runCatching{flow.prepare("123")}.isFailure)
        val update=flow.prepare("123",true)
        assertTrue(update.updating)
        assertTrue(runCatching{flow.submit(update.id,true)}.isFailure)
        assertEquals("original",bodies[1]["updateCredentialId"].asString)
        assertEquals(7,bodies[1]["expectedRevision"].asInt)
        assertFalse(bodies[1]["autoSync"].asBoolean)
        val retry=flow.prepare("123",true)
        assertEquals(update.id,retry.id);assertTrue(retry.updating)
        assertTrue(runCatching{flow.submit(retry.id,true)}.isFailure)
        assertEquals(bodies[1],bodies[2])
    }
    @Test fun rejectsClosedMode()=runBlocking{
        val f=Fixture(cap);val v=f.flow.prepare("123")
        f.capability=JsonParser.parseString("""{"sources":[]}""").asJsonObject
        assertTrue(runCatching{f.flow.submit(v.id,true)}.isFailure);assertEquals(2,f.calls.size)
    }
}
