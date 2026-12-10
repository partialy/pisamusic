package cn.partialy.pm.ui.discover

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.model.DiscoverBannerConfigDto
import cn.partialy.pm.model.DiscoverBannerItemDto
import cn.partialy.pm.model.DiscoverFaqDto
import cn.partialy.pm.model.DiscoverInfo
import cn.partialy.pm.model.DiscoverModuleIds
import cn.partialy.pm.model.DiscoverNativeDefaults
import cn.partialy.pm.model.DiscoverNativeLayoutDto
import cn.partialy.pm.model.DiscoverNativeModuleDto
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.api.MusicContributionLeaderboard
import cn.partialy.pm.network.checkin.CheckinLogItemDto
import cn.partialy.pm.network.checkin.CheckinStatusDto
import cn.partialy.pm.ui.discover.nativeui.DiscoverBlockItem
import cn.partialy.pm.ui.discover.nativeui.DiscoverNativeUiState
import cn.partialy.pm.ui.discover.nativeui.DiscoverNewSongItem
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverNativeModelsTest {

    private val gson = Gson()

    @Test
    fun `default layout contains all 9 modules including firefly_top3 without checkin_quota`() {
        val layout = DiscoverNativeDefaults.createDefaultLayout()
        assertEquals(9, layout.modules.size)
        assertEquals(DiscoverModuleIds.ALL, layout.modules.map { it.id })
        assertTrue(layout.modules.any { it.id == DiscoverModuleIds.FIREFLY_TOP3 })
        assertTrue(layout.modules.none { it.id == "checkin_quota" })
        assertEquals(4, layout.serviceEntries.size)
    }

    @Test
    fun `normalized drops legacy checkin_quota and auto-enables firefly_top3`() {
        val raw = DiscoverNativeLayoutDto(
            modules = listOf(
                DiscoverNativeModuleDto(id = "checkin_quota", enabled = true, sortOrder = 0),
                DiscoverNativeModuleDto(id = DiscoverModuleIds.ADMIN_BANNER, enabled = true, sortOrder = 1),
                DiscoverNativeModuleDto(id = "unknown_block", enabled = true, sortOrder = 2),
                DiscoverNativeModuleDto(id = DiscoverModuleIds.NEW_SONGS, enabled = false, sortOrder = 3),
            ),
        )
        val normalized = raw.normalized()
        assertEquals(9, normalized.modules.size)
        assertTrue(normalized.modules.none { it.id == "unknown_block" })
        assertTrue(normalized.modules.none { it.id == "checkin_quota" })
        val firefly = normalized.modules.first { it.id == DiscoverModuleIds.FIREFLY_TOP3 }
        assertTrue(firefly.enabled)
        assertEquals(false, normalized.modules.first { it.id == DiscoverModuleIds.NEW_SONGS }.enabled)
    }

    @Test
    fun `buildBlocks respects order, enabled flags, firefly leaderboard toggle and skips empty collections`() {
        val layout = DiscoverNativeLayoutDto(
            modules = listOf(
                DiscoverNativeModuleDto(id = DiscoverModuleIds.FAQ_QUICK, enabled = true, sortOrder = 0),
                DiscoverNativeModuleDto(id = DiscoverModuleIds.NOTICE_STRIP, enabled = true, sortOrder = 1),
                DiscoverNativeModuleDto(id = DiscoverModuleIds.FIREFLY_TOP3, enabled = true, sortOrder = 2),
                DiscoverNativeModuleDto(id = DiscoverModuleIds.LISTEN_TOGETHER, enabled = true, sortOrder = 3),
                DiscoverNativeModuleDto(id = DiscoverModuleIds.ADMIN_BANNER, enabled = true, sortOrder = 4),
            ),
            notices = emptyList(),
            banner = DiscoverBannerConfigDto(
                items = listOf(DiscoverBannerItemDto(id = "b1", title = "Banner 1")),
            ),
            faqs = listOf(DiscoverFaqDto(id = "f1", question = "Q1", answer = "A1")),
        )
        val state = DiscoverNativeUiState(
            layout = layout,
            newSongs = listOf(
                DiscoverNewSongItem(
                    song = SongInfo(id = "s1", type = SongType.WY, name = "Song", artist = "Artist", coverUrl = ""),
                    sourceKey = "wy",
                    sourceLabel = "云音乐",
                ),
            ),
        )

        val blocks = DiscoverBlockItem.buildBlocks(state)
        assertEquals(
            listOf(
                DiscoverModuleIds.FAQ_QUICK,
                DiscoverModuleIds.FIREFLY_TOP3,
                DiscoverModuleIds.LISTEN_TOGETHER,
                DiscoverModuleIds.ADMIN_BANNER,
            ),
            blocks.map { it.stableId },
        )

        val disabledFirefly = DiscoverBlockItem.buildBlocks(
            state.copy(fireflyLeaderboard = MusicContributionLeaderboard(enabled = false)),
        )
        assertFalse(disabledFirefly.any { it.stableId == DiscoverModuleIds.FIREFLY_TOP3 })
    }

    @Test
    fun `CheckinStatusDto deserializes monthLogs and extraQuotaGranted fields`() {
        val json = """
            {
              "enabled": true,
              "serverDay": "2026-12-10",
              "monthKey": "2026-12",
              "currentStreak": 5,
              "monthLogs": [
                {
                  "id": "log_1",
                  "checkinDay": "2026-12-09",
                  "streakDays": 4,
                  "cycleDay": 4,
                  "rewardType": "both",
                  "extraQuotaGranted": 10,
                  "vipDaysGranted": 3,
                  "rewardLabel": "额外下载 +10 次 + VIP 3 天"
                }
              ]
            }
        """.trimIndent()
        val parsed = gson.fromJson(json, CheckinStatusDto::class.java)
        assertEquals(1, parsed.monthLogs.size)
        val item: CheckinLogItemDto = parsed.monthLogs.first()
        assertEquals(10, item.extraQuotaGranted)
        assertEquals(3, item.vipDaysGranted)
        assertEquals("额外下载 +10 次 + VIP 3 天", item.displayRewardLabel())
    }

    @Test
    fun `DiscoverInfo deserializes both legacy and nativeLayout responses`() {
        val legacyJson = """{"url":"https://example.com/discover","updatedAt":1765000000000,"businessH5":null}"""
        val legacy = gson.fromJson(legacyJson, DiscoverInfo::class.java)
        assertEquals("https://example.com/discover", legacy.url)
        assertNull(legacy.nativeLayout)

        val action = PmActionBinding(default = "pm://action/open_search")
        val nativeJson = gson.toJson(
            DiscoverInfo(
                url = "https://example.com/discover",
                updatedAt = 1765000000000L,
                nativeLayout = DiscoverNativeLayoutDto(
                    notices = listOf(DiscoverNoticeDto(id = "n1", title = "公告", action = action)),
                    faqMoreAction = action,
                ),
            ),
        )
        val parsed = gson.fromJson(nativeJson, DiscoverInfo::class.java)
        assertNotNull(parsed.nativeLayout)
        assertEquals(1, parsed.nativeLayout?.notices?.size)
        assertEquals("pm://action/open_search", parsed.nativeLayout?.faqMoreAction?.default)
    }
}
