package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.api.ConceptVipHistory
import cn.partialy.pm.conceptvip.api.HistoryRecord
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class ConceptVipHistoryTest {
    private val now=Instant.parse("2026-12-12T04:00:00Z").toEpochMilli()
    private fun read(raw:String,time:Long=now)=ConceptVipHistory.read(Json.parseToJsonElement(raw).jsonObject,time)
    @Test fun explicitDatesOnly(){
        val result=read("""{"status":1,"data":{"records":[
          {"date":"2026-12-01","received":true},{"day":"2026-12-02","is_receive":0},
          {"date":"2026-12-03"},{"vip_end_time":"2026-12-04","received":1},
          {"date":"2026-12-13","received":1},{"date":"2026-11-30","received":1},
          {"date":"2026-12-05","received":1},{"date":"2026-12-05","received":0},
          {"date":"2026-12-06","received":1,"is_get":0}
        ]}}""")
        assertEquals("known",result.state)
        assertEquals(listOf(HistoryRecord("2026-12-01",true),HistoryRecord("2026-12-02",false)),result.records)
    }
    @Test fun unknownIsNotAnEmptyMonth(){
        assertEquals("unknown",read("""{"status":1,"data":[]}""").state)
        assertTrue(read("""{"status":0,"data":[{"date":"2026-12-01","received":1}]}""").records.isEmpty())
        assertTrue(read("""{"status":1,"data":[{"date":"2026-12-00","received":1}]}""").records.isEmpty())
    }
    @Test fun beijingDay(){
        val result=read("""{"status":1,"data":[{"date":"2026-12-13","received":1}]}""",Instant.parse("2026-12-12T16:01:00Z").toEpochMilli())
        assertEquals(listOf(HistoryRecord("2026-12-13",true)),result.records)
    }
}
