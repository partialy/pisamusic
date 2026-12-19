package cn.partialy.pm.customsource
import cn.partialy.pm.customsource.model.ProviderMode
import cn.partialy.pm.customsource.resolver.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
class ProviderExecutionTest {
    @Test fun onlyConfirmedServerFailureAllowsLocalFallback(){
        val trace=cn.partialy.pm.fault.PlaybackRequestTrace("","","","","","",502,"","","gateway timeout","")
        assertFalse(isExplicitNoMediaResponse(trace))
        assertTrue(isExplicitNoMediaResponse(trace.copy(errorMessage="音源返回无效的媒体地址")))
        assertFalse(canFallbackFromServer(cn.partialy.pm.player.source.NoAvailableSourceException(attempts=listOf(cn.partialy.pm.player.source.PlaybackSourceAttempt(cn.partialy.pm.model.SongType.KG,stage="resolve_url",outcome="timeout")))))
    }
    @Test fun sixLocalFourServer()=runBlocking {
        var server=0
        var local=0
        repeat(10){i->
            val result=executeProviderOrder(ProviderMode.custom_first,{local++;if(i<6)"local" else null},{server++;"server"},{false})
            assertEquals(i<6,result is ProviderResult.Local)
        }
        assertEquals(10,local);assertEquals(4,server)
    }
    @Test fun serverFirstAndNoAmbiguousRetry()=runBlocking {
        val calls=mutableListOf<String>()
        val result=executeProviderOrder(ProviderMode.builtin_first,{calls+="local";"local"},{calls+="server";throw IllegalStateException("quota")},{it.message=="quota"})
        assertTrue(result is ProviderResult.Local);assertEquals(listOf("server","local"),calls)
        calls.clear()
        assertTrue(runCatching{executeProviderOrder(ProviderMode.builtin_first,{calls+="local";"local"},{calls+="server";throw IllegalStateException("unknown")},{false})}.isFailure)
        assertEquals(listOf("server"),calls)
    }
}
