package cn.partialy.pm.download.quota

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtraQuotaHistoryModelsTest {
    @Test
    fun serverPagePreservesSignedDeltaBalancesAndOffset() {
        val response = Gson().fromJson(
            """{"success":true,"code":0,"msg":"","data":{"list":[{"id":"a","delta":-3,"balanceBefore":12,"balanceAfter":9,"sourceType":"download_charge","createdAt":1796889600000},{"id":"b","delta":8,"balanceBefore":4,"balanceAfter":12,"sourceType":"daily_checkin","createdAt":1796803200000}],"total":30,"offset":20,"limit":20,"hasMore":true}}""",
            ExtraQuotaHistoryResponse::class.java,
        )
        assertTrue(response.success)
        assertNotNull(response.data)
        val page = requireNotNull(response.data)
        assertEquals(20, page.offset)
        assertEquals(20, page.limit)
        assertEquals(30, page.total)
        assertTrue(page.hasMore)
        assertEquals(-3L, page.list[0].delta)
        assertEquals(12L, page.list[0].balanceBefore)
        assertEquals(9L, page.list[0].balanceAfter)
        assertEquals(1796889600000L, page.list[0].createdAt)
        assertEquals("-3 次", page.list[0].deltaLabel())
        assertEquals("下载扣减", page.list[0].sourceLabel())
        assertEquals("+8 次", page.list[1].deltaLabel())
        assertEquals("每日签到", page.list[1].sourceLabel())
    }

    @Test
    fun sourceTypesStayLocalizedIncludingFutureUnknownTypes() {
        val labels = mapOf(
            "register_gift" to "注册赠送",
            "redeem_code" to "兑换码",
            "daily_checkin" to "每日签到",
            "credential_contribution" to "萤火计划奖励",
            "admin_adjust" to "管理员调整",
            "download_charge" to "下载扣减",
            "subject_closed" to "账号注销",
            "correction" to "余额修正",
            "benefit_grant" to "权益发放",
            "future_type" to "其他配额变动",
        )
        labels.forEach { (key, label) ->
            assertEquals(label, ExtraQuotaHistoryItem(sourceType = key).sourceLabel())
        }
    }
}
