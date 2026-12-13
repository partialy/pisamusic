package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.api.HistoryRecord
import cn.partialy.pm.conceptvip.api.HistoryView
import cn.partialy.pm.conceptvip.checkin.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ConceptVipReceiptTest{
    private val now=Instant.parse("2026-12-12T02:00:00Z").toEpochMilli()
    private val day="2026-12-12"
    private class Journal(var entry:ClaimAttempt?=null):ConceptVipClaimJournal{
        override fun read(userid:String,day:String)=entry
        override fun reserve(attempt:ClaimAttempt):Boolean{if(entry!=null)return false;entry=attempt;return true}
        override fun confirm(userid:String,day:String){entry=requireNotNull(entry).copy(confirmed=true)}
    }
    private fun history(received:Boolean?=null)=HistoryView(if(received==null)"unknown" else "known","2026-12",
        if(received==null)emptyList() else listOf(HistoryRecord(day,received)),now)
    @Test fun confirmedReceiptPersists(){
        val j=Journal()
        assertEquals("claimed",ConceptVipReceipt.reconcile("123",day,history(true),j,now).state)
        assertTrue(j.entry!!.confirmed)
    }
    @Test fun pendingBecomesConfirmed(){
        val j=Journal(ClaimAttempt("123",day,now-1000))
        assertEquals("confirmed",ConceptVipReceipt.reconcile("123",day,history(true),j,now).local)
        assertTrue(j.entry!!.confirmed)
    }
    @Test fun noReceiptDoesNotGrantEligibility(){
        val j=Journal()
        assertEquals("unknown",ConceptVipReceipt.reconcile("123",day,history(),j,now).state)
        assertEquals("unclaimed",ConceptVipReceipt.reconcile("123",day,history(false),j,now).state)
        assertNull(j.entry)
    }
    @Test fun contradictionsDoNotEraseJournal(){
        val j=Journal(ClaimAttempt("123",day,now-1000))
        assertEquals("unknown",ConceptVipReceipt.reconcile("123",day,history(false),j,now).state)
        assertFalse(j.entry!!.confirmed)
        j.entry=j.entry!!.copy(confirmed=true)
        assertEquals("conflict",ConceptVipReceipt.reconcile("123",day,history(false),j,now).state)
        assertTrue(j.entry!!.confirmed)
    }
    @Test fun staleAndCrossDayRejected(){
        val j=Journal()
        assertEquals("unknown",ConceptVipReceipt.reconcile("123",day,history(true).copy(checkedAt=now-31000),j,now).state)
        assertEquals("unknown",ConceptVipReceipt.reconcile("123",day,history(true),j,now+86400000).state)
        assertNull(j.entry)
    }
}
