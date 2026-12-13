package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.checkin.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ConceptVipCheckinCoordinatorTest{
    private val time=Instant.parse("2026-12-12T02:00:00Z").toEpochMilli()
    private inner class Fixture{
        var now=time;var revision="r1";var state=BenefitState.ELIGIBLE;var claims=0
        var inspectOverride:(suspend (ClaimContext)->BenefitSnapshot)?=null
        var claimOverride:(suspend ()->Unit)?=null
        val records=mutableMapOf<Pair<String,String>,ClaimAttempt>()
        val journal=object:ConceptVipClaimJournal{
            override fun read(userid:String,day:String)=records[userid to day]
            override fun reserve(attempt:ClaimAttempt)=records.putIfAbsent(attempt.userid to attempt.day,attempt)==null
            override fun confirm(userid:String,day:String){
                val key=userid to day;records[key]=requireNotNull(records[key]).copy(confirmed=true)
            }
        }
        val provider=object:ConceptVipBenefitProvider{
            override fun revision(userid:String)=revision
            override suspend fun inspect(context:ClaimContext)=inspectOverride?.invoke(context)?:BenefitSnapshot(context,state,now,"fixture")
            override suspend fun claimEligible(context:ClaimContext,eligibility:BenefitSnapshot){
                claims++;if(claimOverride!=null)claimOverride!!.invoke()else state=BenefitState.CLAIMED
            }
        }
        fun runner()=ConceptVipCheckinCoordinator(provider,journal,{now})
    }
    @Test fun nonEligibleNeverMutates()=runBlocking{
        for(state in listOf(BenefitState.CLAIMED,BenefitState.NOT_ELIGIBLE,BenefitState.UNKNOWN,BenefitState.INVALID)){
            val f=Fixture();f.state=state;f.runner().run("123");assertEquals(0,f.claims)
        }
    }
    @Test fun explicitFreshEvidenceRequired()=runBlocking{
        val f=Fixture();f.inspectOverride={BenefitSnapshot(it,BenefitState.ELIGIBLE,time,null)}
        assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"))
        f.inspectOverride={BenefitSnapshot(it,BenefitState.ELIGIBLE,time-31000,"fixture")}
        assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"));assertEquals(0,f.claims)
    }
    @Test fun verifiesLostResponse()=runBlocking{
        val f=Fixture();f.claimOverride={f.state=BenefitState.CLAIMED;error("timeout")}
        assertEquals(CheckinResult.SUCCESS,f.runner().run("123"))
        assertTrue(f.records.values.single().confirmed);assertEquals(1,f.claims)
    }
    @Test fun pendingBlocksRestartAndRelogin()=runBlocking{
        val f=Fixture();f.claimOverride={}
        assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"))
        f.revision="r2";assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"))
        assertEquals(1,f.claims)
        f.state=BenefitState.CLAIMED;assertEquals(CheckinResult.SUCCESS,f.runner().run("123"))
    }
    @Test fun observedClaimBlocksContradictoryUpstream()=runBlocking{
        val f=Fixture();f.state=BenefitState.CLAIMED
        assertEquals(CheckinResult.ALREADY_CLAIMED,f.runner().run("123"))
        f.state=BenefitState.ELIGIBLE;assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"));assertEquals(0,f.claims)
    }
    @Test fun wrongScopeRejected()=runBlocking{
        val f=Fixture()
        for(change in 0..2){
            f.inspectOverride={c->BenefitSnapshot(when(change){0->c.copy(userid="456");1->c.copy(revision="old");else->c.copy(day="2026-12-11")},BenefitState.ELIGIBLE,time,"fixture")}
            assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"))
        }
        assertEquals(0,f.claims)
    }
    @Test fun changedAccountOrDateRejected()=runBlocking{
        val f=Fixture()
        f.inspectOverride={f.revision="r2";BenefitSnapshot(it,BenefitState.ELIGIBLE,time,"fixture")}
        assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"))
        f.inspectOverride={f.now+=86400000;BenefitSnapshot(it,BenefitState.ELIGIBLE,time,"fixture")}
        assertEquals(CheckinResult.NEEDS_VERIFICATION,f.runner().run("123"));assertEquals(0,f.claims)
    }
    @Test fun concurrentRunRejected()=runBlocking{
        val f=Fixture();val started=CompletableDeferred<Unit>();val finish=CompletableDeferred<Unit>()
        f.inspectOverride={started.complete(Unit);finish.await();BenefitSnapshot(it,BenefitState.CLAIMED,time)}
        val runner=f.runner();val pending=async{runner.run("123")};started.await()
        assertEquals(CheckinResult.BUSY,runner.run("123"));finish.complete(Unit);assertEquals(CheckinResult.ALREADY_CLAIMED,pending.await())
    }
    @Test fun journalFailurePreventsMutation()=runBlocking{
        val f=Fixture()
        val broken=object:ConceptVipClaimJournal{
            override fun read(userid:String,day:String):ClaimAttempt?=null
            override fun reserve(attempt:ClaimAttempt):Boolean=error("disk full")
            override fun confirm(userid:String,day:String)=Unit
        }
        assertEquals(CheckinResult.NEEDS_VERIFICATION,ConceptVipCheckinCoordinator(f.provider,broken,{time}).run("123"))
        assertEquals(0,f.claims)
    }
}
