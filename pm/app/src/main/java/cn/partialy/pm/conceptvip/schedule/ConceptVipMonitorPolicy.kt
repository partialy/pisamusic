package cn.partialy.pm.conceptvip.schedule

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

@Serializable
internal data class MonitorSettings(val startup:Boolean=false,val daily:Boolean=false,val minute:Int=480,val notify:Boolean=false,val accounts:List<String> = emptyList()){
    fun validate(){
        require((!startup&&!daily||accounts.isNotEmpty())&&minute in 0..1439 && accounts.size<=20 && accounts.distinct().size==accounts.size &&
            accounts.all{it.matches(Regex("[1-9][0-9]{0,29}"))}){"状态检查设置无效"}
    }
}
@Serializable
internal data class MonitorRecord(val uid:String,val at:Long,val state:String,val trigger:String,val active:Int?=null)
@Serializable
internal data class MonitorData(val settings:MonitorSettings=MonitorSettings(),val records:List<MonitorRecord> = emptyList()){
    fun validate(){
        settings.validate()
        require(records.size<=200&&records.all{it.uid.matches(Regex("[1-9][0-9]{0,29}"))&&it.at>0&&
            it.state in setOf("checking","known","unknown","error")&&it.trigger in setOf("startup","daily")&&(it.active==null||it.active>=0)})
    }
}
internal object ConceptVipMonitorPolicy{
    fun due(d:MonitorData,now:Long,trigger:String,zone:ZoneId):List<String>{
        val s=d.settings
        val time=Instant.ofEpochMilli(now).atZone(zone)
        if(trigger=="startup"){if(!s.startup)return emptyList()}
        else if(trigger!="daily"||!s.daily||time.hour*60+time.minute<s.minute)return emptyList()
        return s.accounts.filter{uid->d.records.none{r->r.uid==uid&&(r.at>now||
            ConceptVipSchedulePolicy.businessDay(r.at)==ConceptVipSchedulePolicy.businessDay(now)||
            Instant.ofEpochMilli(r.at).atZone(zone).toLocalDate()==time.toLocalDate())}}
    }
    fun put(d:MonitorData,r:MonitorRecord)=d.copy(records=(listOf(r)+d.records.filterNot{it.uid==r.uid&&it.at==r.at}).take(200))
}
