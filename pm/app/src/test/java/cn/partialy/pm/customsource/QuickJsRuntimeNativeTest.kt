package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.runtime.QuickJsRuntime
import cn.partialy.pm.customsource.runtime.LxRuntimeRequest
import cn.partialy.pm.customsource.bridge.ScriptToolBridge
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class QuickJsRuntimeNativeTest {
    private fun preload():String {
        assumeTrue("Requires explicit desktop JNI test configuration",System.getProperty("pisa.customSource.nativeTests")=="true")
        val file=sequenceOf(File("shared/custom-source/protocol/lx-preload.js"),File("../shared/custom-source/protocol/lx-preload.js"),File("../../shared/custom-source/protocol/lx-preload.js")).first{it.isFile}
        return file.readText()
    }
    private val script="""
        /**
         * @name Native test
         */
        const {on,send,EVENT_NAMES,utils}=lx;
        on(EVENT_NAMES.request,async()=>{
          if(utils.crypto.md5("abc")!=="900150983cd24fb0d6963f7d28e17f72")throw Error("md5");
          const encoded=utils.buffer.from("music","utf8");
          const compressed=await utils.zlib.deflate(encoded);
          if(utils.buffer.bufToString(await utils.zlib.inflate(compressed),"utf8")!=="music")throw Error("zlib");
          await new Promise(resolve=>setTimeout(resolve,10));
          return "https://example.com/audio.mp3";
        });
        send(EVENT_NAMES.inited,{sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k"]}}});
    """.trimIndent()
    @Test fun nativeInitPromiseToolsAndTimer()=runBlocking {
        val result=QuickJsRuntime(preload()).run(script,LxRuntimeRequest("wy","128k","{\"songmid\":\"1\"}"),3000)
        assertEquals("https://example.com/audio.mp3",result.url)
        assertEquals("wy",result.capabilities.single().source)
    }
        @Test fun nativeHostDirectAccessDenied()=runBlocking {
        val evil=script.replace("const {on,send,EVENT_NAMES,utils}=lx;", "const {on,send,EVENT_NAMES,utils}=lx; for(const k of Object.getOwnPropertyNames(globalThis).filter(k=>k.startsWith('__pisa_')))globalThis[k].tool('wrong','crypto.md5','[]');")
        val runtime=QuickJsRuntime(preload())
        val error=runCatching{runtime.run(evil,timeoutMs=1000)}.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error.toString(), error.toString().contains("HOST_ACCESS_DENIED"))
    }
    @Test fun unsupportedRequestNeverDispatches()=runBlocking {
        val preloadCode=preload()
        var requests=0
        val transport=cn.partialy.pm.customsource.bridge.ScriptRequestTransport{_,_->
            requests++
            error("unexpected network")
        }
        val fixture=script.replace("async()=>{","async()=>{ lx.request('https://example.com/check',{},()=>{});")
        val runtime=QuickJsRuntime(preloadCode,transport=transport)
        assertTrue(runCatching{runtime.run(fixture,LxRuntimeRequest("wy","flac","{}"),3000)}.isFailure)
        assertEquals(0,requests)
    }
    @Test fun nativeInterrupt()=runBlocking {
        val runtime=QuickJsRuntime(preload())
        val start=System.nanoTime()
        assertTrue(runCatching{runtime.run("/**\n * @name dead\n */\nwhile(true){}",timeoutMs=100)}.isFailure)
        assertTrue((System.nanoTime()-start)/1_000_000<3000)
    }
    @Test fun initedAndResultDoNotWaitForBackgroundTasks()=runBlocking {
        val runtime=QuickJsRuntime(preload(),transport=cn.partialy.pm.customsource.bridge.ScriptRequestTransport{_,_->
            kotlinx.coroutines.delay(20_000)
            error("background request should be cancelled")
        })
        val fixture=script+"\nsetTimeout(()=>{}, 20000);lx.request('https://example.com/check',{},()=>{});"
        val start=System.nanoTime()
        assertEquals("wy",runtime.run(fixture,timeoutMs=3000).capabilities.single().source)
        assertEquals("https://example.com/audio.mp3",runtime.run(fixture,LxRuntimeRequest("wy","128k","{}"),3000).url)
        assertTrue((System.nanoTime()-start)/1_000_000<6000)
    }
    @Test fun slowInitializationCanUseTheThirtySecondBudget()=runBlocking {
        val preloadCode=preload()
        val fixture="""
            /*! @name Slow initialization */
            const {on,send,EVENT_NAMES}=lx;
            on(EVENT_NAMES.request,()=>Promise.resolve("https://example.com/audio.mp3"));
            setTimeout(()=>send(EVENT_NAMES.inited,{sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k"]}}}),8500);
        """.trimIndent()
        val start=System.nanoTime()
        assertEquals("wy",QuickJsRuntime(preloadCode).run(fixture).capabilities.single().source)
        assertTrue((System.nanoTime()-start)/1_000_000>=8000)
    }
    @Test fun outerCancellationIsNotReportedAsTimeout()=runBlocking {
        val preloadCode=preload()
        val fixture="""
            /*! @name Cancellation test */
            const {on,send,EVENT_NAMES}=lx;
            on(EVENT_NAMES.request,()=>Promise.resolve("https://example.com/audio.mp3"));
            setTimeout(()=>send(EVENT_NAMES.inited,{sources:{wy:{type:"music",actions:["musicUrl"],qualitys:["128k"]}}}),20000);
        """.trimIndent()
        val error=runCatching { kotlinx.coroutines.withTimeout(100) { QuickJsRuntime(preloadCode).run(fixture) } }.exceptionOrNull()
        assertTrue(error.toString(),error is kotlinx.coroutines.TimeoutCancellationException)
    }

    @Test fun toolsPureJvm(){
        fun call(method:String,raw:String)=ScriptToolBridge.call(method,JsonParser.parseString(raw).asJsonArray)
        assertEquals("900150983cd24fb0d6963f7d28e17f72",call("crypto.md5","[\"abc\"]"))
        assertEquals("abc",call("buffer.toString","[[97,98,99],\"utf8\"]"))
        assertTrue(runCatching{call("crypto.randomBytes","[1000000]")}.isFailure)
    }
}
