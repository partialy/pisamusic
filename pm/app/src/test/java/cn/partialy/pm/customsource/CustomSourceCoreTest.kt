package cn.partialy.pm.customsource
import cn.partialy.pm.customsource.model.*
import cn.partialy.pm.customsource.protocol.LxProtocolAdapter
import cn.partialy.pm.customsource.resolver.*
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class CustomSourceCoreTest {
    @Test fun protocolAndRouting() {
        val caps = LxProtocolAdapter.parseCapabilities(JsonParser.parseString("""{"sources":{"wy":{"type":"music","actions":["musicUrl"],"qualitys":["128k","bad"]}}}""").asJsonObject)
        assertEquals(listOf("128k"), caps.single().qualities)
        assertEquals("A", LxProtocolAdapter.parseMetadata("/**\n * @name A\n */").name)
        assertEquals("tx", LxProtocolAdapter.platform("qq"))
        assertNull(LxProtocolAdapter.platform("kg-lite"))
        fun script(id: String, priority: Int) = CustomSourceRecord(id,"hash",ScriptMetadata(id),true,priority,caps,importedAt=0,updatedAt=0)
        val state = CustomSourceRegistry(enabled=true,scripts=listOf(script("a",1),script("b",0)))
        assertEquals(listOf(ResourceCandidate.Custom("b","hash"),ResourceCandidate.Custom("a","hash"),ResourceCandidate.Builtin), CustomSourceCandidatePlanner.plan(state,"wy","128k",true))
        assertEquals(listOf(ResourceCandidate.Builtin),CustomSourceCandidatePlanner.plan(state,"wy","128k",false))
        assertTrue(CustomSourceCandidatePlanner.plan(state.copy(playbackMode=ProviderMode.custom_only),"wy","128k",false).isEmpty())
    }
}
