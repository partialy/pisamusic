package cn.partialy.pm.conceptvip.checkin

import cn.partialy.pm.conceptvip.api.HistoryView
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy

internal data class ReceiptView(val day:String,val state:String,val local:String,val checkedAt:Long)

/** Reconcile explicit history only; never submits a claim. */
internal object ConceptVipReceipt {
    fun reconcile(uid:String,day:String,history:HistoryView,journal:ConceptVipClaimJournal,now:Long):ReceiptView{
        val unknown=ReceiptView(day,"unknown","none",now)
        if(day!=ConceptVipSchedulePolicy.businessDay(now).toString()||history.month!=day.take(7)||
            ConceptVipSchedulePolicy.businessDay(history.checkedAt).toString()!=day||
            history.checkedAt>now||now-history.checkedAt>30_000)return unknown
        val prior=journal.read(uid,day)
        val local=when{prior==null->"none";prior.confirmed->"confirmed";else->"pending"}
        val rows=history.records.filter{it.date==day}
        if(history.state!="known"||rows.size!=1)return unknown.copy(local=local)
        if(!rows.single().received)return unknown.copy(local=local,state=when(local){
            "confirmed"->"conflict";"pending"->"unknown";else->"unclaimed"
        })
        if(prior==null)journal.reserve(ClaimAttempt(uid,day,now,confirmed=true))
        val actual=journal.read(uid,day)?:error("领取记录未保存")
        if(!actual.confirmed)journal.confirm(uid,day)
        return unknown.copy(state="claimed",local="confirmed")
    }
}
