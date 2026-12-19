package cn.partialy.pm.customsource

import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.customsource.runtime.IsolatedRuntimeClient
import cn.partialy.pm.customsource.runtime.LxRuntimeRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IsolatedRuntimeDeviceTest {
    private val app get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun script(handler:String)="""
        /**
         * @name isolated fixture
         */
        const {on,send,EVENT_NAMES,request}=lx;
        on(EVENT_NAMES.request,$handler);
        send(EVENT_NAMES.inited,{sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k"]}}});
    """.trimIndent()
    private val request=LxRuntimeRequest("wy","128k","{}")
    @Test fun isolatedInitializationAndResolve()=runBlocking {
        assertFalse(Process.isIsolated())
        val runtime=IsolatedRuntimeClient(app)
        val result=runtime.run(script("async()=> 'https://example.com/test-audio.mp3'"),request)
        assertEquals("https://example.com/test-audio.mp3",result.url)
        assertEquals("wy",result.capabilities.single().source)
    }
    @Test fun binderLargeScriptAndPrivateNetworkDenied()=runBlocking {
        val runtime=IsolatedRuntimeClient(app)
        val large=script("async()=> 'https://example.com/test-audio.mp3'")+"\n/*"+"x".repeat(1_100_000)+"*/"
        assertNotNull(runtime.run(large,request).url)
        val blocked=script("""()=>new Promise((resolve,reject)=>{
            request("http://127.0.0.1:1/private",{},error=>{
                if(error && String(error).includes("SECURITY_VIOLATION"))resolve("https://example.com/blocked");
                else reject(Error("expected security rejection"));
            });
        })""")
        assertEquals("https://example.com/blocked",runtime.run(blocked,request,network=true).url)
    }
    @Test fun interruptThenRecover()=runBlocking {
        val runtime=IsolatedRuntimeClient(app)
        assertTrue(runCatching{runtime.run("/**\n * @name timeout\n */\nwhile(true){}",timeoutMs=1500)}.isFailure)
        assertNotNull(runtime.run(script("async()=> 'https://example.com/test-audio.mp3'"),request).url)
    }
}
