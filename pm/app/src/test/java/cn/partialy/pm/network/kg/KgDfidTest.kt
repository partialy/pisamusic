package cn.partialy.pm.network.kg

import cn.partialy.pm.network.repository.extractDfidFromRegisterDev
import com.google.gson.JsonParser
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KgDfidTest {

    private class MemoryDfidStore(private var value: String? = null) : DfidStore {
        var writes = 0
        override fun read(): String? = value
        override fun write(dfid: String?) {
            writes++
            value = dfid
        }
    }

    @Test
    fun holderLoadsPersistedValueAndPersistsOnceWritten() {
        val store = MemoryDfidStore("persisted-dfid")
        val holder = DfidHolder(store)
        assertEquals("persisted-dfid", holder.dfid)

        holder.dfid = "  new-dfid  "
        assertEquals("new-dfid", holder.dfid)
        assertEquals("new-dfid", store.read())
        assertEquals(1, store.writes)

        holder.clear()
        assertNull(holder.dfid)
        assertNull(store.read())
    }

    @Test
    fun interceptorAttachesDfidToKgRequestsButSkipsRegisterDevAndExisting() {
        val holder = DfidHolder(MemoryDfidStore("dfid-xyz"))
        val recorded = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor(DfidInterceptor(holder))
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                recorded += req.url.toString()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("{}".toResponseBody())
                    .build()
            })
            .build()

        client.newCall(Request.Builder().url("https://example.test/kg-service/search?keywords=test").build()).execute().close()
        client.newCall(Request.Builder().url("https://example.test/kg-service/register/dev").build()).execute().close()
        client.newCall(Request.Builder().url("https://example.test/kg-service/search?keywords=test&dfid=custom").build()).execute().close()

        assertEquals("https://example.test/kg-service/search?keywords=test&dfid=dfid-xyz", recorded[0])
        assertEquals("https://example.test/kg-service/register/dev", recorded[1])
        assertEquals("https://example.test/kg-service/search?keywords=test&dfid=custom", recorded[2])
    }

    @Test
    fun extractDfidHandlesNormalObjectAndArrayErrorPayload() {
        val ok = JsonParser.parseString("""{"status":1,"error_code":0,"data":{"dfid":"  abc_123  "}}""").asJsonObject
        val arrayPayload = JsonParser.parseString("""{"status":0,"error_code":0,"data":[]}""").asJsonObject
        val emptyPayload = JsonParser.parseString("""{"status":1,"error_code":0,"data":{"dfid":""}}""").asJsonObject

        assertEquals("abc_123", extractDfidFromRegisterDev(ok))
        assertNull(extractDfidFromRegisterDev(arrayPayload))
        assertNull(extractDfidFromRegisterDev(emptyPayload))
        assertNull(extractDfidFromRegisterDev(null))
    }
}
