package cn.partialy.pm.network.comment

import cn.partialy.pm.model.SongType
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class CommentEvidenceTest {
    private val epochs = mutableMapOf<String,String>()
    private var now = 10_000L
    private val index = CommentEvidence({ epochs[it] ?: "0" }, { k,v -> epochs[k]=v }, { now })
    private val account = CommentAccountSession(SongType.KG,"123","fixture","revision-1")
    private fun row(id:String, own:Boolean?, special:String="456") =
        SongComment(id,"测试","", "文本","",0,0,special,ownedByMe=own)
    private fun page(vararg rows:SongComment) = CommentPage(rows.toList(),rows.size.toLong(),false,resourceId="456")

    @Test fun ownershipRequiresRealReadAndSameAccountSongAndRoot() {
        val root=row("1",true)
        assertTrue(index.record(account,"10",null,page(root,row("2",false)),"0"))
        assertNotNull(index.verifiedTarget(account,"10",null,"1",true,false))
        assertNull(index.verifiedTarget(account,"10",null,"2",true,false))
        assertNull(index.verifiedTarget(account,"11",null,"1",true,false))
        assertNull(index.verifiedTarget(CommentAccountSession(SongType.KG,"123","fixture","revision-2"),"10",null,"1",true,false))
        index.record(account,"10",row("9",false),page(row("3",true)),"0")
        assertNull(index.verifiedTarget(account,"10","9","3",true,false))
        index.record(account,"10",root,page(row("3",true)),"0")
        assertEquals("1",index.verifiedTarget(account,"10","1","3",true,false)?.rootId)
    }
    @Test fun invalidationIsSongScopedAndRejectsLateRead() {
        index.record(account,"10",null,page(row("1",true)),"0")
        index.record(account,"11",null,page(row("2",true)),"0")
        index.invalidate(SongType.KGL,"10")
        assertNotEquals("0",index.epoch(SongType.KG,"10"))
        assertEquals(index.epoch(SongType.KG,"10"),index.epoch(SongType.KGL,"10"))
        assertEquals("0",index.epoch(SongType.KG,"11"))
        assertNull(index.verifiedTarget(account,"10",null,"1",true,false))
        assertNotNull(index.verifiedTarget(account,"11",null,"2",true,false))
        assertFalse(index.record(account,"10",null,page(row("1",true)),"0"))
    }
    @Test fun evidenceExpiresAndAnonymousNeverGetsOwnership() {
        index.record(account,"10",null,page(row("1",true)),"0")
        now+=10*60_000L+1
        assertNull(index.verifiedTarget(account,"10",null,"1",true,false))
        val kg=JsonParser.parseString("""{"id":"1","user_id":"123","content":"test"}""").asJsonObject
        assertNull(mapKgWyComment(kg,true,true)?.ownedByMe)
        assertEquals(true,mapKgWyComment(kg,true,true,"123",true)?.ownedByMe)
        val qq=JsonParser.parseString("""{"CommentList":{"Comments":[{"CmId":"x","IsSelf":1,"IsPraised":0}]}}""").asJsonObject
        assertNull(mapQqNativeCommentPage(qq,null).items.single().ownedByMe)
        assertEquals(true,mapQqNativeCommentPage(qq,null,authenticated=true).items.single().ownedByMe)
    }
}
