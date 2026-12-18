package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.protocol.*
import com.google.gson.Gson
import com.google.gson.JsonParser
import com.google.gson.JsonObject
import java.io.File
import org.junit.Assert.*
import org.junit.Test
class LxMetadataFactsTest {
    private val gson=Gson()
    private val fixtures by lazy { sequenceOf(File("shared/custom-source/fixtures/metadata-facts-cases.json"),File("../shared/custom-source/fixtures/metadata-facts-cases.json"),File("../../shared/custom-source/fixtures/metadata-facts-cases.json")).first{it.isFile}.readText().let{JsonParser.parseString(it).asJsonObject} }
    private fun input(key:String)=gson.fromJson(fixtures.getAsJsonObject(key),LxTrackFacts::class.java)
    private fun rows(key:String,field:String)=fixtures.getAsJsonObject(key).getAsJsonArray(field).map{it.asJsonObject}
    @Test fun kgExactHashAndAudioId(){
        val rows=rows("kg","rows");val f=LxMetadataFacts.kg(input("kg"),rows)
        val info=LxMusicInfoAdapter.build(f,"320k")
        assertEquals(rows[0].get("FileHash").asString,info["hash"])
        assertEquals("123",info["songmid"]);assertEquals("456",info["albumAudioId"])
        assertEquals(4,f.qualityFacts.size)
        assertEquals(3,LxMetadataFacts.kg(input("kg"),listOf(rows[0].deepCopy().apply{addProperty("ResFileHash","0".repeat(32))})).qualityFacts.size)
        assertFalse(gson.toJson(info).contains("not exported"))
        val missing=rows[0].deepCopy().apply{remove("Audioid")}
        assertTrue(runCatching{LxMetadataFacts.kg(input("kg"),listOf(missing))}.isFailure)
        assertTrue(runCatching{LxMetadataFacts.kg(input("kg"),rows+rows[0])}.isFailure)
    }
    @Test fun verifiedDynamicQuality(){
        val wy=LxMetadataFacts.dynamic(input("wy"),rows("wy","entries"))
        assertEquals(listOf(LxQualityFact("128k","1.00MB"),LxQualityFact("flac","10.00MB")),wy.qualityFacts)
        val qq=LxMetadataFacts.dynamic(input("qq"),rows("qq","entries"))
        assertEquals(listOf("128k","320k","flac"),qq.qualityFacts.map{it.type})
        assertTrue(runCatching{LxMusicInfoAdapter.build(qq,"flac24bit")}.isFailure)
    }
    @Test fun kwExactQuality(){
        val f=LxMetadataFacts.kw(input("kw"),rows("kw","rows"))
        assertEquals(listOf(LxQualityFact("128k","1.23MB"),LxQualityFact("flac","20.5MB")),f.qualityFacts)
        assertEquals("678",LxMusicInfoAdapter.build(f,"flac")["albumId"])
    }
}
