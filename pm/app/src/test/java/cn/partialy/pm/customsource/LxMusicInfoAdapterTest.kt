package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.protocol.LxMusicInfoAdapter
import cn.partialy.pm.customsource.protocol.LxTrackFacts
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LxMusicInfoAdapterTest {
    private val gson=GsonBuilder().serializeNulls().create()
    private fun cases()=sequenceOf(File("shared/custom-source/fixtures/music-info-cases.json"),File("../shared/custom-source/fixtures/music-info-cases.json"),File("../../shared/custom-source/fixtures/music-info-cases.json")).first{it.isFile}.readText().let{JsonParser.parseString(it).asJsonArray}
    @Test fun fiveSharedFixtures(){
        for(row in cases()){
            val obj=row.asJsonObject
            val input=gson.fromJson(obj.get("input"),LxTrackFacts::class.java)
            assertEquals(input.source,obj.get("expected"),gson.toJsonTree(LxMusicInfoAdapter.build(input,obj.get("requested").asString)))
        }
    }
    @Test fun noGuessingIdentifiersOrQuality(){
        val facts=cases().map{gson.fromJson(it.asJsonObject.get("input"),LxTrackFacts::class.java)}
        val kg=facts.first{it.source=="kg"};val qq=facts.first{it.source=="qq"};val mg=facts.first{it.source=="migu"}
        assertTrue(runCatching{LxMusicInfoAdapter.build(kg.copy(extra=mapOf("album_audio_id" to "456")),"flac")}.isFailure)
        assertTrue(runCatching{LxMusicInfoAdapter.build(qq.copy(extra=mapOf("songmid" to qq.id)),"128k")}.isFailure)
        assertTrue(runCatching{LxMusicInfoAdapter.build(mg.copy(extra=mapOf("song_id" to "SONG123")),"128k")}.isFailure)
        assertTrue(runCatching{LxMusicInfoAdapter.build(kg,"320k")}.isFailure)
        assertFalse("img" in LxMusicInfoAdapter.build(qq.copy(coverUrl="https://example.com/x?token=private"),"128k"))
    }
}
