package cn.partialy.pm.feedback

import cn.partialy.pm.network.api.SystemApiService
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.http.Body
import retrofit2.http.POST
import cn.partialy.pm.model.FeedbackMarkReadResponse
import retrofit2.converter.gson.GsonConverterFactory

class FeedbackUnreadStoreTest {
    @After fun reset() = FeedbackUnreadStore.clear()

    @Test fun twoRepliesAreOnlyConsumedIndividually() {
        FeedbackUnreadStore.clear()
        FeedbackUnreadStore.replaceIfCurrent(FeedbackUnreadStore.revision, 2, setOf("A", "B"))
        val oldRevision = FeedbackUnreadStore.revision
        assertEquals(2, FeedbackUnreadStore.count)
        FeedbackUnreadStore.confirm("A", "v1", true)
        assertEquals(1, FeedbackUnreadStore.count)
        assertTrue(FeedbackUnreadStore.applyConfirmed(FeedbackHistoryItemDto(id = "A", repliedAt = "v1")).replyRead)
        assertFalse(FeedbackUnreadStore.applyConfirmed(FeedbackHistoryItemDto(id = "B", repliedAt = "v1")).replyRead)
        FeedbackUnreadStore.confirm("A", "v1", true)
        FeedbackUnreadStore.replaceIfCurrent(oldRevision, 2, setOf("A", "B"))
        assertEquals(1, FeedbackUnreadStore.count)
        FeedbackUnreadStore.confirm("B", "v1", false)
        assertEquals(0, FeedbackUnreadStore.count)
        assertFalse(FeedbackUnreadStore.applyConfirmed(FeedbackHistoryItemDto(id = "A", repliedAt = "v2")).replyRead)
    }

    @Test fun accountClearRejectsOldSnapshot() {
        FeedbackUnreadStore.clear()
        val old = FeedbackUnreadStore.revision
        FeedbackUnreadStore.clear()
        FeedbackUnreadStore.replaceIfCurrent(old, 2, setOf("A", "B"))
        assertEquals(0, FeedbackUnreadStore.count)
    }

    interface LegacyFeedbackApi {
        @POST("api/feedback/replies/mark-read")
        suspend fun mark(@Body body: Map<String, Any>): FeedbackMarkReadResponse
    }

    @Test fun legacyMapSignatureRejectedBeforeNetwork() {
        val client = OkHttpClient.Builder().addInterceptor {
            error("旧接口不应到达网络层")
        }.build()
        val api = Retrofit.Builder().baseUrl("https://example.invalid/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(LegacyFeedbackApi::class.java)
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { api.mark(mapOf("all" to true)) }
        }
        assertTrue(error.message.orEmpty().contains("wildcard"))
    }

    @Test fun retrofitSendsSingleIdAndParsesMarked() = runBlocking {
        var sent = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("/api/feedback/replies/mark-read", request.url.encodedPath)
            assertEquals("Bearer test-token", request.header("Authorization"))
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            assertEquals("""{"ids":["A"]}""", buffer.readUtf8())
            sent = true
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"success":true,"msg":"ok","data":{"marked":1}}""".toResponseBody()).build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://example.invalid/").client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(SystemApiService::class.java)
        val response = api.markFeedbackRepliesRead("Bearer test-token", FeedbackMarkReadRequest(listOf("A")))
        assertTrue(sent)
        assertEquals(1, response.data?.marked)
    }
}
