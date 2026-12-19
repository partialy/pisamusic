package cn.partialy.pm.customsource.protocol

import com.google.gson.JsonObject
import java.util.Locale

/** Exact metadata evidence, never a configured quality catalog or a guessed ID. */
object LxMetadataFacts {
    private fun JsonObject.text(key:String):String?=get(key)?.takeIf{it.isJsonPrimitive}?.asString?.trim()?.takeIf{it.isNotEmpty()}
    private fun JsonObject.obj(key:String):JsonObject?=get(key)?.takeIf{it.isJsonObject}?.asJsonObject
    private fun id(value:String?)=value?.takeIf{it.matches(Regex("[1-9][0-9]{0,19}"))}
    private fun hash(value:String?)=value?.takeIf{it.matches(Regex("[a-fA-F0-9]{32}"))&&it.any{c->c!='0'}}?.lowercase(Locale.ROOT)
    private fun sizeText(bytes:Long?):String?=bytes?.takeIf{it>0}?.let{
        String.format(Locale.ROOT,"%.2fMB",it/1048576.0)
    }
    private val kgFields=linkedMapOf("128k" to "FileHash","320k" to "HQFileHash","flac" to "SQFileHash","flac24bit" to "ResFileHash")
    private val wireQualities=mapOf(
        "wy" to mapOf("standard" to "128k","exhigh" to "320k","lossless" to "flac","hires" to "flac24bit"),
        "qq" to mapOf("standard" to "128k","high" to "320k","lossless" to "flac"),
    )
    /** An exact KG search row supplies standard and per-quality hashes. MixSongID is not Audioid. */
    fun kg(input:LxTrackFacts,rows:List<JsonObject>):LxTrackFacts {
        require(input.source=="kg"){"SOURCE_UNSUPPORTED"}
        val expected=hash(input.id)?:error("METADATA_INCOMPLETE")
        val matches=rows.take(20).filter{row->
            kgFields.values.any{hash(row.text(it))==expected}||hash(row.text("SuperFileHash"))==expected
        }
        // Ambiguous rows with differing metadata must not be silently selected.
        val verified=matches.mapNotNull{row->
            val audio=id(row.text("Audioid"))?:return@mapNotNull null
            val base=hash(row.text("FileHash"))?:return@mapNotNull null
            val facts=kgFields.mapNotNull{(q,key)->hash(row.text(key))?.let{LxQualityFact(q,hash=it)}}
            val extra=buildMap{
                put("audio_id",audio)
                id(row.text("AlbumID"))?.let{put("album_id",it)}
                id(row.text("MixSongID"))?.let{put("album_audio_id",it)}
            }
            input.copy(id=base,extra=extra,qualityFacts=facts)
        }.distinct()
        require(verified.size==1&&matches.size==verified.size){"METADATA_INCOMPLETE"}
        return verified.single()
    }
    /** Existing official quality response, indexed only by explicit exists=true and a positive size. */
    fun dynamic(input:LxTrackFacts,entries:List<JsonObject>):LxTrackFacts {
        val mapping=wireQualities[input.source]?:error("SOURCE_UNSUPPORTED")
        val facts=entries.mapNotNull{entry->
            if(entry.get("exists")?.let{it.isJsonPrimitive&&it.asJsonPrimitive.isBoolean&&it.asBoolean}!=true)return@mapNotNull null
            val q=mapping[entry.text("quality")]?:return@mapNotNull null
            val size=sizeText(entry.text("size")?.toLongOrNull())?:return@mapNotNull null
            LxQualityFact(q,size)
        }.groupBy{it.type}.values.mapNotNull{it.distinct().singleOrNull()}
        return input.copy(qualityFacts=facts)
    }
    /** KW search responses contain per-song quality entries, not the global provider catalog. */
    fun kw(input:LxTrackFacts,rows:List<JsonObject>):LxTrackFacts {
        require(input.source=="kw"){"SOURCE_UNSUPPORTED"}
        val exact=rows.take(20).filter{it.text("id")==input.id}.singleOrNull()?:error("METADATA_INCOMPLETE")
        val block=exact.obj("quality")?:error("METADATA_INCOMPLETE")
        val mapping=linkedMapOf("standard" to "128k","exhigh" to "320k","lossless" to "flac","hires" to "flac24bit")
        val facts=mapping.mapNotNull{(key,type)->
            val size=block.obj(key)?.text("size")?.takeIf{it.matches(Regex("[0-9]+(?:\\.[0-9]+)?\\s*(?:B|KB|MB|GB)",RegexOption.IGNORE_CASE))&&it.takeWhile{c->c.isDigit()||c=='.'}.toDoubleOrNull()?.let{n->n>0}==true}
            size?.let{LxQualityFact(type,it)}
        }
        val extra=buildMap{id(exact.text("album_id"))?.let{put("album_id",it)}}
        return input.copy(extra=extra,qualityFacts=facts)
    }
}
