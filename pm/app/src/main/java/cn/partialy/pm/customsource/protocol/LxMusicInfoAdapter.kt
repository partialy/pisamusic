package cn.partialy.pm.customsource.protocol

import cn.partialy.pm.customsource.model.CustomSourceLimits
import cn.partialy.pm.customsource.security.ScriptNetworkPolicy

data class LxQualityFact(val type:String,val size:String?=null,val hash:String?=null)
data class LxTrackFacts(
    val source:String,val id:String,val name:String,val singer:String,val album:String?=null,
    val durationMs:Long?=null,val coverUrl:String?=null,val extra:Map<String,String>?=null,
    val qualityFacts:List<LxQualityFact>,
)

/** 与共享 fixture 对齐。仅转换已确认字段，不猜测歌曲 ID 或音质。 */
object LxMusicInfoAdapter {
    private fun numeric(value:String?)=value?.takeIf{it.matches(Regex("[1-9]\\d{0,19}"))}
    private fun mid(value:String?)=value?.takeIf{it.matches(Regex("[a-zA-Z0-9]{1,32}"))}
    private fun hash(value:String?)=value?.takeIf{it.matches(Regex("[0-9a-fA-F]{32}"))&&it.any{c->c!='0'}}
    private fun miguId(value:String?)=value?.takeIf{it.matches(Regex("[a-zA-Z0-9_-]{1,191}"))}
    private fun required(value:String?)=value?:error("METADATA_INCOMPLETE")
    fun build(input:LxTrackFacts,requested:String):Map<String,Any?> {
        val source=LxProtocolAdapter.platform(input.source)?:error("SOURCE_UNSUPPORTED")
        require(input.name.isNotBlank()&&input.singer.isNotBlank()){"METADATA_INCOMPLETE"}
        val extra=input.extra.orEmpty()
        val types=mutableListOf<Map<String,Any?>>()
        val seen=mutableSetOf<String>()
        for(q in input.qualityFacts){
            if(q.type !in CustomSourceLimits.qualities||q.type in seen)continue
            val h=if(source=="kg")hash(q.hash)else null
            if(source=="kg"&&h==null)continue
            seen.add(q.type)
            types.add(buildMap { put("type",q.type);put("size",q.size?.takeIf{it.length<=64});if(h!=null)put("hash",h) })
        }
        require(requested in seen){"METADATA_INCOMPLETE"}
        val result=linkedMapOf<String,Any?>("source" to source,"name" to input.name,"singer" to input.singer,
            "albumName" to input.album.orEmpty(),"types" to types,"_types" to types.associate{it["type"].toString() to it.filterKeys{k->k!="type"}})
        input.durationMs?.takeIf{it>0}?.let { ms->
            val seconds=ms/1000
            result["interval"]=(seconds/60).toString().padStart(2,'0')+":"+(seconds%60).toString().padStart(2,'0')
        }
        input.coverUrl?.let{raw->runCatching{ScriptNetworkPolicy.parseUrl(raw)}.getOrNull()?.takeIf{it.query==null}?.let{result["img"]=it.toString()}}
        numeric(extra["album_id"])?.let{result["albumId"]=it}
        when(source){
            "kg"->{
                result["songmid"]=required(numeric(extra["audio_id"]))
                result["hash"]=required(hash(input.id))
                numeric(extra["album_audio_id"])?.let{result["albumAudioId"]=it}
            }
            "tx"->{
                result["songmid"]=required(mid(input.id))
                require(!input.id.all(Char::isDigit)&&(extra["songmid"]==null||extra["songmid"]==input.id)){"METADATA_INCOMPLETE"}
                result["strMediaMid"]=required(mid(extra["media_mid"]))
                numeric(extra["song_id"])?.let{result["songId"]=it}
                mid(extra["album_mid"])?.let{result["albumMid"]=it}
            }
            "mg"->{
                result["songmid"]=required(miguId(extra["song_id"]))
                result["copyrightId"]=required(miguId(extra["copyright_id"]))
            }
            "wy","kw"->result["songmid"]=required(numeric(input.id))
        }
        return result
    }
}
