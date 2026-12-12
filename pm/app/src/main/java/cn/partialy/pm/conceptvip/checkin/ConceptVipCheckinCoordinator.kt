package cn.partialy.pm.conceptvip.checkin

import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class BenefitState { ELIGIBLE, CLAIMED, NOT_ELIGIBLE, UNKNOWN, INVALID }
internal enum class CheckinResult { SUCCESS, ALREADY_CLAIMED, NOT_ELIGIBLE, NEEDS_VERIFICATION, BUSY, LOGIN_REQUIRED }
internal data class ClaimContext(val userid:String,val revision:String,val day:String)
internal data class BenefitSnapshot(val context:ClaimContext,val state:BenefitState,val checkedAt:Long,val eligibilityRef:String?=null){
    override fun toString()="BenefitSnapshot(state=$state, checkedAt=$checkedAt)"
}
internal data class ClaimAttempt(val userid:String,val day:String,val reservedAt:Long,val confirmed:Boolean=false)
internal interface ConceptVipBenefitProvider {
    /** Device-local authenticated account revision. */
    fun revision(userid:String):String?
    suspend fun inspect(context:ClaimContext):BenefitSnapshot
    /** Only invoke an authorized claim endpoint with explicit eligibility evidence. */
    suspend fun claimEligible(context:ClaimContext,eligibility:BenefitSnapshot)
}
internal interface ConceptVipClaimJournal{
    fun read(userid:String,day:String):ClaimAttempt?
    /** Durable atomic insert, unique per account and Beijing day. */
    fun reserve(attempt:ClaimAttempt):Boolean
    fun confirm(userid:String,day:String)
}

/** Shared across trigger paths; uncertain submissions remain verification-only after restart. */
internal class ConceptVipCheckinCoordinator(
    private val provider:ConceptVipBenefitProvider,
    private val journal:ConceptVipClaimJournal,
    private val clock:()->Long=System::currentTimeMillis,
){
    private val active=mutableSetOf<String>()
    private fun day()=ConceptVipSchedulePolicy.businessDay(clock()).toString()
    private fun current(c:ClaimContext)=day()==c.day&&provider.revision(c.userid)==c.revision
    private suspend fun inspect(c:ClaimContext):BenefitSnapshot?{
        currentCoroutineContext().ensureActive()
        if(!current(c))return null
        val snapshot=provider.inspect(c);val now=clock()
        currentCoroutineContext().ensureActive()
        return snapshot.takeIf{current(c)&&it.context==c&&it.checkedAt<=now&&now-it.checkedAt<=30_000&&
            ConceptVipSchedulePolicy.businessDay(it.checkedAt).toString()==c.day}
    }
    suspend fun run(userid:String):CheckinResult{
        if(!userid.matches(Regex("[1-9][0-9]{0,29}")))return CheckinResult.LOGIN_REQUIRED
        if(!synchronized(active){active.add(userid)})return CheckinResult.BUSY
        try{
            currentCoroutineContext().ensureActive()
            val revision=provider.revision(userid)?.takeIf{it.isNotBlank()}?:return CheckinResult.LOGIN_REQUIRED
            val c=ClaimContext(userid,revision,day())
            val prior=journal.read(userid,c.day)
            val snapshot=inspect(c)
            if(snapshot?.state==BenefitState.CLAIMED){
                if(prior!=null&&!prior.confirmed){journal.confirm(userid,c.day);return CheckinResult.SUCCESS}
                if(prior==null)journal.reserve(ClaimAttempt(userid,c.day,clock(),confirmed=true))
                return CheckinResult.ALREADY_CLAIMED
            }
            if(prior!=null)return CheckinResult.NEEDS_VERIFICATION
            if(snapshot?.state==BenefitState.INVALID)return CheckinResult.LOGIN_REQUIRED
            if(snapshot?.state==BenefitState.NOT_ELIGIBLE)return CheckinResult.NOT_ELIGIBLE
            if(snapshot?.state!=BenefitState.ELIGIBLE||snapshot.eligibilityRef.isNullOrBlank()||
                snapshot.eligibilityRef.length>1024||!current(c))return CheckinResult.NEEDS_VERIFICATION
            if(!journal.reserve(ClaimAttempt(userid,c.day,clock())))return CheckinResult.BUSY
            currentCoroutineContext().ensureActive()
            if(!current(c)||clock()-snapshot.checkedAt>30_000||clock()<snapshot.checkedAt)return CheckinResult.NEEDS_VERIFICATION
            try{provider.claimEligible(c,snapshot)}
            catch(e:CancellationException){throw e}
            catch(_:Exception){/* May have committed. Only re-read the receipt. */}
            if(inspect(c)?.state!=BenefitState.CLAIMED)return CheckinResult.NEEDS_VERIFICATION
            journal.confirm(userid,c.day)
            return CheckinResult.SUCCESS
        }catch(e:CancellationException){throw e}
        catch(_:Exception){return CheckinResult.NEEDS_VERIFICATION}
        finally{synchronized(active){active.remove(userid)}}
    }
}
