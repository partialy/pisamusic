package cn.partialy.pm.network.cloudmusic

import cn.partialy.pm.network.api.SystemApiService
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test
import retrofit2.http.GET

class CloudMusicV2ContractTest {
    @Test fun endpointsUseV2() {
        val methods = SystemApiService::class.java.methods.associateBy { it.name }
        assertEquals("api/cloud-music/v2/search", methods.getValue("searchCloudMusic").getAnnotation(GET::class.java).value)
        assertEquals("api/cloud-music/v2/submit/my-history", methods.getValue("getCloudMusicSubmissionHistory").getAnnotation(GET::class.java).value)
    }

    @Test fun searchConsumesServerPagination() {
        val page = Gson().fromJson("""{"list":[{"uuid":"a"}],"total":100,"offset":30,"limit":30,"hasMore":false}""", CloudMusicSearchDto::class.java)
        assertEquals("a", page.list.single().uuid)
        assertEquals(30, page.offset)
        assertFalse(page.hasMore)
    }

    @Test fun historyConsumesServerPagination() {
        val page = Gson().fromJson("""{"list":[{"uuid":"b","status":"rejected"}],"total":1,"offset":0,"limit":30,"hasMore":true}""", CloudMusicSubmissionHistoryDto::class.java)
        assertEquals("b", page.list.single().uuid)
        assertEquals("rejected", page.list.single().status)
        assertTrue(page.hasMore)
    }
}
