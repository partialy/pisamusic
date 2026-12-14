package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.model.*
import cn.partialy.pm.customsource.resolver.*
import cn.partialy.pm.customsource.security.ScriptNetworkPolicy
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class CustomSourceRoutingNetworkTest {
    @Test fun publicAddressPolicy() {
        listOf("127.0.0.1","10.1.2.3","169.254.169.254","100.64.0.1","192.168.1.2","224.1.1.1","::1","fc00::1","fe80::1","2001:db8::1","2002::1").forEach {
            assertFalse(it, ScriptNetworkPolicy.isPublicAddress(InetAddress.getByName(it)))
        }
        assertTrue(ScriptNetworkPolicy.isPublicAddress(InetAddress.getByName("8.8.8.8")))
        assertTrue(ScriptNetworkPolicy.isPublicAddress(InetAddress.getByName("2606:4700:4700::1111")))
        listOf("http://127.1","https://localhost.","https://user:pass@example.com","file:///etc/passwd","https://[::1]").forEach {
            assertTrue(it,runCatching{ScriptNetworkPolicy.parseUrl(it)}.isFailure)
        }
        val mixed=object:Dns{
            override fun lookup(hostname:String)=listOf(InetAddress.getByName("8.8.8.8"),InetAddress.getByName("127.0.0.1"))
        }
        assertTrue(runCatching{ScriptNetworkPolicy.guardedDns(mixed).lookup("example.com")}.isFailure)
    }

    @Test fun serialRoutingAndPermission()=runBlocking {
        val cap=listOf(SourceCapability("wy",listOf("128k")))
        fun row(id:String,p:Int)=CustomSourceRecord(id,id,ScriptMetadata(id),true,p,cap,importedAt=0,updatedAt=0)
        var registry=CustomSourceRegistry(enabled=true,scripts=listOf(row("a",0),row("b",1)))
        val calls=mutableListOf<String>()
        var authorized=true;var denied=false
        val router=ResourceProviderRouter({registry},{authorized},{calls.add("builtin");"builtin-url"},{candidate,_,_->
            calls.add(candidate.id)
            if(denied) throw ResourceResolveException("QUOTA_EXHAUSTED")
            if(candidate.id=="a") throw ResourceResolveException("NO_RESOURCE")
            "https://example.com/audio"
        })
        val input=ResourceResolveInput("wy","128k","{}")
        assertEquals(ResourceCandidate.Custom("b","b"),router.resolve(input).provider)
        assertEquals(listOf("a","b"),calls)
        calls.clear();denied=true
        val error=runCatching{router.resolve(input)}.exceptionOrNull() as ResourceResolveException
        assertEquals("QUOTA_EXHAUSTED",error.code);assertEquals(listOf("a"),calls)
        calls.clear();authorized=false
        assertEquals(ResourceCandidate.Builtin,router.resolve(input).provider);assertEquals(listOf("builtin"),calls)
        registry=registry.copy(playbackMode=ProviderMode.custom_only)
        assertEquals("AUTHORIZATION_REQUIRED",(runCatching{router.resolve(input)}.exceptionOrNull() as ResourceResolveException).code)
    }
}
