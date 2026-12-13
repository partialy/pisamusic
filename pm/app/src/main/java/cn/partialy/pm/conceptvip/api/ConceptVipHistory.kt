package cn.partialy.pm.conceptvip.api

import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal data class HistoryRecord(val date:String,val received:Boolean)
internal data class HistoryView(val state:String,val month:String,val records:List<HistoryRecord>,val checkedAt:Long)

/** Only explicit receipt flags with unambiguous dates are displayed. */
internal object ConceptVipHistory {
    fun read(raw:JsonObject,now:Long):HistoryView{
        val today=Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate()
        val month=today.toString().take(7)
        val unknown=HistoryView("unknown",month,emptyList(),now)
        fun value(e:JsonElement?)=(e as? JsonPrimitive)?.contentOrNull
        if(value(raw["status"])!="1"||(raw["error_code"]!=null&&raw["error_code"]!=JsonNull&&value(raw["error_code"])!="0"))return unknown
        val rows=sortedMapOf<LocalDate,Boolean>()
        val conflicts=mutableSetOf<LocalDate>()
        var visited=0
        fun visit(e:JsonElement?,depth:Int){
            if(depth>6||++visited>2000)return
            when(e){
                is JsonArray -> e.forEach{visit(it,depth+1)}
                is JsonObject -> {
                    val flags=listOf("is_receive","received","is_get").filter{it in e}.map{key->
                        when(value(e[key])){"true","1"->true;"false","0"->false;else->null}
                    }
                    val dates=listOf("date","day","receive_time","receive_date").mapNotNull{key->
                        val s=(e[key] as? JsonPrimitive)?.takeIf{it.isString}?.contentOrNull?:return@mapNotNull null
                        if(!s.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}(?:[ T][0-9]{2}:[0-9]{2}:[0-9]{2})?")))return@mapNotNull null
                        runCatching{LocalDate.parse(s.take(10))}.getOrNull()?.takeIf{it.toString().startsWith("$month-")&&it<=today}
                    }
                    if(flags.isNotEmpty()&&flags.all{it!=null&&it==flags.first()}&&dates.isNotEmpty()&&dates.all{it==dates.first()}){
                        val date=dates.first();val flag=requireNotNull(flags.first())
                        if(rows.containsKey(date)&&rows[date]!=flag)conflicts.add(date)
                        rows[date]=flag
                    }
                    e.values.filter{it is JsonObject||it is JsonArray}.forEach{visit(it,depth+1)}
                }
                else -> Unit
            }
        }
        visit(raw["data"],0)
        val records=rows.filterKeys{it !in conflicts}.map{HistoryRecord(it.key.toString(),it.value)}
        return if(records.isEmpty())unknown else HistoryView("known",month,records,now)
    }
}
