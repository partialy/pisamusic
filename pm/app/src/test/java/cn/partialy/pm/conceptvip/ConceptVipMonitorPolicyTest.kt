package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.schedule.*
import org.junit.Test
import org.junit.Assert.*
import java.time.LocalDateTime
import java.time.ZoneId

class ConceptVipMonitorPolicyTest{
    private val zone=ZoneId.of("Asia/Shanghai")
    private fun at(hour:Int,minute:Int=0)=LocalDateTime.of(2026,12,12,hour,minute).atZone(zone).toInstant().toEpochMilli()
    private val now=at(9)
    @Test fun defaultOff(){
        assertTrue(ConceptVipMonitorPolicy.due(MonitorData(),now,"startup",zone).isEmpty())
        assertTrue(ConceptVipMonitorPolicy.due(MonitorData(),now,"daily",zone).isEmpty())
    }
    @Test fun timeAndSelection(){
        val d=MonitorData(MonitorSettings(daily=true,accounts=listOf("123")))
        assertTrue(ConceptVipMonitorPolicy.due(d,at(7,59),"daily",zone).isEmpty())
        assertEquals(listOf("123"),ConceptVipMonitorPolicy.due(d,now,"daily",zone))
        assertTrue(ConceptVipMonitorPolicy.due(d,now,"startup",zone).isEmpty())
    }
    @Test fun dedupInterruptedAndCompleted(){
        var d=MonitorData(MonitorSettings(startup=true,daily=true,accounts=listOf("123","456")))
        val r=MonitorRecord("123",now-1000,"checking","startup")
        d=ConceptVipMonitorPolicy.put(d,r)
        assertEquals(listOf("456"),ConceptVipMonitorPolicy.due(d,now,"daily",zone))
        assertEquals(listOf("456"),ConceptVipMonitorPolicy.due(d,now,"startup",zone))
        assertEquals(listOf("123","456"),ConceptVipMonitorPolicy.due(d,now+172800000,"daily",zone))
        d=ConceptVipMonitorPolicy.put(d,r.copy(state="known",active=1))
        assertEquals(1,d.records.size)
    }
    @Test fun cappedAndValidated(){
        var d=MonitorData()
        repeat(220){d=ConceptVipMonitorPolicy.put(d,MonitorRecord("123",now+it,"unknown","daily"))}
        assertEquals(200,d.records.size)
        assertTrue(runCatching{MonitorSettings(minute=1440).validate()}.isFailure)
        assertTrue(runCatching{MonitorSettings(accounts=listOf("123","123")).validate()}.isFailure)
        assertTrue(runCatching{MonitorSettings(accounts=(1..21).map{it.toString()}).validate()}.isFailure)
    }
}
