package cn.partialy.pm.conceptvip.checkin

import kotlinx.coroutines.CancellationException

/** The adapter must obtain eligibility from the upstream account/benefit state. */
internal interface ConceptVipBenefitProvider {
    suspend fun inspect(userid: String): BenefitState
    suspend fun claimEligible(userid: String)
}
internal enum class BenefitState { ELIGIBLE, CLAIMED, NOT_ELIGIBLE, UNKNOWN, INVALID }
internal enum class CheckinResult { SUCCESS, ALREADY_CLAIMED, NOT_ELIGIBLE, FAILED, NEEDS_VERIFICATION, BUSY, LOGIN_REQUIRED }

/** All entry points share one instance. Never infer success from an HTTP response alone. */
internal class ConceptVipCheckinCoordinator(private val provider: ConceptVipBenefitProvider) {
    private val active = mutableSetOf<String>()

    suspend fun run(userid: String): CheckinResult {
        if (!synchronized(active) { active.add(userid) }) return CheckinResult.BUSY
        try {
            when (provider.inspect(userid)) {
                BenefitState.CLAIMED -> return CheckinResult.ALREADY_CLAIMED
                BenefitState.NOT_ELIGIBLE -> return CheckinResult.NOT_ELIGIBLE
                BenefitState.INVALID -> return CheckinResult.LOGIN_REQUIRED
                BenefitState.UNKNOWN -> return CheckinResult.NEEDS_VERIFICATION
                BenefitState.ELIGIBLE -> Unit
            }
            // A timeout after a mutating request is ambiguous. Re-read instead of resubmitting.
            try {
                provider.claimEligible(userid)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The response may have been lost after the mutation was committed.
            }
            return if (provider.inspect(userid) == BenefitState.CLAIMED) CheckinResult.SUCCESS else CheckinResult.NEEDS_VERIFICATION
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return CheckinResult.NEEDS_VERIFICATION
        } finally {
            synchronized(active) { active.remove(userid) }
        }
    }
}
