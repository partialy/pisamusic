package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.checkin.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ConceptVipCheckinCoordinatorTest {
    @Test fun onlyEligibleMayClaim() = runBlocking {
        for (state in listOf(BenefitState.CLAIMED, BenefitState.INVALID, BenefitState.NOT_ELIGIBLE, BenefitState.UNKNOWN)) {
            var claims = 0
            val runner = ConceptVipCheckinCoordinator(object : ConceptVipBenefitProvider {
                override suspend fun inspect(userid: String) = state
                override suspend fun claimEligible(userid: String) { claims++ }
            })
            runner.run("123")
            assertEquals(0, claims)
        }
    }
    @Test fun mutationMustBeConfirmed() = runBlocking {
        var calls = 0
        val runner = ConceptVipCheckinCoordinator(object : ConceptVipBenefitProvider {
            override suspend fun inspect(userid: String) = if (calls == 0) BenefitState.ELIGIBLE else BenefitState.CLAIMED
            override suspend fun claimEligible(userid: String) { calls++; error("timeout") }
        })
        assertEquals(CheckinResult.SUCCESS, runner.run("123"))
        assertEquals(1, calls)
    }
    @Test fun concurrentExecutionIsRejected() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<BenefitState>()
        val runner = ConceptVipCheckinCoordinator(object : ConceptVipBenefitProvider {
            override suspend fun inspect(userid: String): BenefitState {
                started.complete(Unit)
                return result.await()
            }
            override suspend fun claimEligible(userid: String) { error("should not claim") }
        })
        val pending = async { runner.run("123") }
        started.await()
        assertEquals(CheckinResult.BUSY, runner.run("123"))
        result.complete(BenefitState.CLAIMED)
        assertEquals(CheckinResult.ALREADY_CLAIMED, pending.await())
    }
}
