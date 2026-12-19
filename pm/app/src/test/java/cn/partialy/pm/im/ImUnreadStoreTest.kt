package cn.partialy.pm.im

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImUnreadStoreTest {

    private fun startupSummary(
        available: Boolean = true,
        enabled: Boolean = true,
        role: String = ImRole.USER,
        authorId: String = "author-1",
        authorEpoch: Int = 1,
        configRevision: Int = 2,
        unreadCount: Int? = 3,
        activeUnreadCount: Int? = 2,
        archivedUnreadCount: Int? = 1,
        unreadVersion: Long? = 10L,
    ) = StartupImSummaryDto(
        available = available,
        enabled = enabled,
        role = role,
        author = if (enabled) StartupImAuthorDto(id = authorId, nickname = "官方作者", avatar = "/uploads/a.png") else null,
        authorEpoch = authorEpoch,
        configRevision = configRevision,
        autoReleaseEnabled = true,
        releaseDelaySeconds = 120,
        maxTextLength = 2000,
        unreadCount = unreadCount,
        activeUnreadCount = activeUnreadCount,
        archivedUnreadCount = archivedUnreadCount,
        unreadVersion = unreadVersion,
    )

    @Test
    fun startupUnavailable_neverOverwritesExistingUnreadWithZero() {
        val persistence = InMemoryImUnreadPersistence()
        val store = ImUnreadStore(persistence)

        store.applyStartupSummary("u1", startupSummary(unreadCount = 5, activeUnreadCount = 5, archivedUnreadCount = 0, unreadVersion = 12L))
        assertEquals(5, store.current.unreadCount)
        assertTrue(store.current.available)

        // 服务端读取异常返回 available=false 与 null 未读：不得清零既有未读
        store.applyStartupSummary(
            "u1",
            StartupImSummaryDto(
                available = false,
                enabled = false,
                unreadCount = null,
                activeUnreadCount = null,
                archivedUnreadCount = null,
                unreadVersion = null,
            ),
        )
        assertFalse(store.current.available)
        assertEquals(5, store.current.unreadCount)
        assertEquals(12L, store.current.unreadVersion)
        assertTrue(store.current.enabled)
    }

    @Test
    fun unreadVersionIsMonotonic_ignoresStaleSnapshots() {
        val store = ImUnreadStore(InMemoryImUnreadPersistence())
        store.applyStartupSummary("u1", startupSummary(unreadCount = 4, unreadVersion = 20L))

        // 更旧版本的推送/热刷新不得倒灌
        val accepted = store.applyUnreadSummary(
            "u1",
            ImUnreadSummaryDto(unreadCount = 9, activeUnreadCount = 9, archivedUnreadCount = 0, unreadVersion = 15L),
        )
        assertFalse(accepted)
        assertEquals(4, store.current.unreadCount)
        assertEquals(20L, store.current.unreadVersion)

        // 更新版本正常推进
        val newerAccepted = store.applyUnreadSummary(
            "u1",
            ImUnreadSummaryDto(unreadCount = 1, activeUnreadCount = 0, archivedUnreadCount = 1, unreadVersion = 21L),
        )
        assertTrue(newerAccepted)
        assertEquals(1, store.current.unreadCount)
        assertEquals(21L, store.current.unreadVersion)
    }

    @Test
    fun entryBubbleDismissal_hidesEntryBadgeOnlyUntilNewMessageArrives() {
        val store = ImUnreadStore(InMemoryImUnreadPersistence())
        store.applyStartupSummary("u1", startupSummary(unreadCount = 3, unreadVersion = 10L))
        assertTrue(store.current.showEntryBubble)

        // 打开消息列表消除入口气泡，但保留真实未读数 3
        store.markEntryBadgeDismissed()
        assertFalse(store.current.showEntryBubble)
        assertEquals(3, store.current.unreadCount)

        // 收到新消息 unreadVersion 推进至 11 -> 入口气泡重新亮起
        store.applyUnreadSummary(
            "u1",
            ImUnreadSummaryDto(unreadCount = 4, activeUnreadCount = 3, archivedUnreadCount = 1, unreadVersion = 11L),
        )
        assertTrue(store.current.showEntryBubble)
        assertEquals(4, store.current.unreadCount)
    }

    @Test
    fun accountIsolationAndPersistence_switchAccountsCleanly() {
        val persistence = InMemoryImUnreadPersistence()
        val store1 = ImUnreadStore(persistence)
        store1.applyStartupSummary("u1", startupSummary(unreadCount = 6, unreadVersion = 8L))
        store1.applyStartupSummary("u2", startupSummary(unreadCount = 2, unreadVersion = 3L))

        assertEquals("u2", store1.current.userId)
        assertEquals(2, store1.current.unreadCount)

        // 模拟重启进程后加载 u1
        val store2 = ImUnreadStore(persistence)
        store2.switchAccount("u1")
        assertEquals(6, store2.current.unreadCount)
        assertEquals(8L, store2.current.unreadVersion)

        // 退出登录清空当前活跃态
        store2.switchAccount(null)
        assertEquals("", store2.current.userId)
        assertEquals(0, store2.current.unreadCount)
        assertFalse(store2.current.showEntryBubble)
    }

    @Test
    fun effectiveEntryVisibility_requiresAllFourConditions() {
        val store = ImUnreadStore(InMemoryImUnreadPersistence())
        store.applyStartupSummary("u1", startupSummary(enabled = true, authorEpoch = 1))

        assertTrue(store.current.isEffectiveEntryVisible(loggedIn = true, sidebarBuiltinEnabled = true))
        assertFalse(store.current.isEffectiveEntryVisible(loggedIn = false, sidebarBuiltinEnabled = true))
        assertFalse(store.current.isEffectiveEntryVisible(loggedIn = true, sidebarBuiltinEnabled = false))

        store.applyConfigChanged(
            ImConfigChangedEvent(
                enabled = false,
                authorEpoch = 1,
                configRevision = 3,
                author = null,
            ),
        )
        assertFalse(store.current.isEffectiveEntryVisible(loggedIn = true, sidebarBuiltinEnabled = true))
    }

    @Test
    fun peerProfileRevision_accepts13DigitTimestampFromServer() {
        val json = """
            {
              "code": 0,
              "success": true,
              "msg": "ok",
              "data": {
                "list": [
                  {
                    "id": "conv-1",
                    "peerProfile": {
                      "userId": "u-normal",
                      "displayName": "普通用户",
                      "avatarUrl": "",
                      "isOfficial": false,
                      "profileRevision": 1797298763652
                    }
                  }
                ],
                "total": 1,
                "offset": 0,
                "limit": 20,
                "hasMore": false
              }
            }
        """.trimIndent()
        val type = object : TypeToken<ImApiResponse<ImPaginatedList<ImConversationDto>>>() {}.type
        val parsed = Gson().fromJson<ImApiResponse<ImPaginatedList<ImConversationDto>>>(json, type)
        assertEquals(1797298763652L, parsed.data?.list?.firstOrNull()?.peerProfile?.profileRevision)
    }
}
