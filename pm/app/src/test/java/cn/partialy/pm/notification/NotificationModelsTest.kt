package cn.partialy.pm.notification

import cn.partialy.pm.pmdoc.PmDocBlock
import cn.partialy.pm.pmdoc.PmDocParser
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationModelsTest {

    private val gson = Gson()

    @Test
    fun deserializesNotificationDetailWithPmDocV1Body() {
        val raw = """
            {
              "id": "notif-1",
              "category": "benefit",
              "templateCode": "benefit_granted",
              "title": "你收到一笔新的权益发放",
              "summary": "VIP 30 天",
              "tone": "emerald",
              "read": true,
              "readAt": 1700000100000,
              "createdAt": 1700000000000,
              "body": {
                "schemaVersion": 1,
                "blocks": [
                  {
                    "type": "paragraph",
                    "inlines": [{ "type": "text", "text": "系统已为你的账号发放新的权益。" }]
                  },
                  {
                    "type": "kv_card",
                    "tone": "emerald",
                    "items": [
                      { "label": "发放内容", "value": "VIP 30 天", "accent": true }
                    ]
                  },
                  {
                    "type": "action_bar",
                    "actions": [
                      {
                        "label": "前往通知中心",
                        "binding": { "default": "pm://action/open_page?page=notifications" }
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val dto = gson.fromJson(raw, NotificationDetailDto::class.java)
        assertEquals("notif-1", dto.id)
        assertEquals("benefit", dto.category)
        assertTrue(dto.read)
        assertNotNull(dto.body)
        assertEquals(3, dto.body!!.blocks.size)
        assertTrue(dto.body!!.blocks[1] is PmDocBlock.KvCard)
        val kv = dto.body!!.blocks[1] as PmDocBlock.KvCard
        assertEquals("VIP 30 天", kv.items.first().value)
        val bar = dto.body!!.blocks[2] as PmDocBlock.ActionBar
        assertEquals("open_page", PmDocParser.androidOperation(bar.actions.first().binding))
    }

    @Test
    fun notificationUnreadStoreUpdatesDecrementsAndClearsSafely() {
        NotificationUnreadStore.clear()
        assertEquals(0, NotificationUnreadStore.count)
        assertNull(NotificationUnreadStore.latestAt.value)

        NotificationUnreadStore.update(5, 1700000000000L)
        assertEquals(5, NotificationUnreadStore.count)
        assertEquals(1700000000000L, NotificationUnreadStore.latestAt.value)

        NotificationUnreadStore.decrement()
        assertEquals(4, NotificationUnreadStore.count)

        NotificationUnreadStore.update(-3, null)
        assertEquals(0, NotificationUnreadStore.count)

        NotificationUnreadStore.decrement()
        assertEquals(0, NotificationUnreadStore.count)
    }

    @Test
    fun deserializesNotificationDetailWithGenericActionStatesAndAppealButton() {
        val appealUri = "pm://action/appeal_20028?credentialId=cred-1&notificationId=notif-20028"
        val raw = """
            {
              "id": "notif-20028",
              "category": "system",
              "templateCode": "firefly_credential_20028",
              "actionStates": {
                "$appealUri": {
                  "actionKey": "appeal_20028:cred-1",
                  "status": "completed",
                  "label": "已启用",
                  "executable": false,
                  "completedAt": 1700000200000
                }
              },
              "actionStatus": "completed",
              "actionLabel": "已启用",
              "title": "凭据异常提醒",
              "summary": "触发 20028",
              "tone": "amber",
              "read": true,
              "createdAt": 1700000000000,
              "body": {
                "schemaVersion": 1,
                "blocks": [
                  {
                    "type": "action_bar",
                    "actions": [
                      {
                        "label": "重新校验并启用",
                        "binding": { "default": "$appealUri" }
                      },
                      {
                        "label": "前往萤火计划",
                        "binding": { "default": "pm://action/open_page?page=credential_contribution&tab=mine" }
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val dto = gson.fromJson(raw, NotificationDetailDto::class.java)
        val state = dto.actionStates?.get(appealUri)?.toUiState()
        assertNotNull(state)
        assertEquals("completed", state!!.status)
        assertEquals("已启用", state.label)
        assertTrue(state.isDisabled)
        val bar = dto.body!!.blocks.first() as PmDocBlock.ActionBar
        assertEquals(2, bar.actions.size)
        assertEquals("appeal_20028", PmDocParser.androidOperation(bar.actions[0].binding))
        assertEquals("open_page", PmDocParser.androidOperation(bar.actions[1].binding))
    }
}
