package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.checkin.ConceptVipCheckinOutcome
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogArchive
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogBus
import cn.partialy.pm.conceptvip.checkin.ConceptVipLogEvent
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import cn.partialy.pm.conceptvip.ui.ConceptVipBannerAction
import cn.partialy.pm.conceptvip.ui.ConceptVipBannerDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant

class ConceptVipBannerDispatcherTest {

    private fun outcome(
        userid: String = "12345",
        nickname: String = "测试账号",
        success: Boolean = true,
        vipEndTime: String = "2026-12-20 10:00:00",
        error: String = "",
    ) = ConceptVipCheckinOutcome(
        userid = userid,
        nickname = nickname,
        success = success,
        listenStatus = if (success) "成功" else "失败",
        adClaimCount = if (success) 8 else 0,
        adClaimTotal = 8,
        dayVipStatus = if (success) "成功" else "-",
        upgradeStatus = if (success) "成功" else "-",
        vipEndTime = vipEndTime,
        vipType = "svip",
        vipRemainDays = if (success) 7 else -1,
        error = error,
    )

    @Test
    fun bannerDecisionFollowsForegroundAndSystemNotificationRules() {
        assertEquals(
            ConceptVipBannerAction.SHOW_NOW,
            ConceptVipBannerDispatcher.decideBannerAction(hasForegroundActivity = true, systemNotified = true),
        )
        assertEquals(
            ConceptVipBannerAction.SHOW_NOW,
            ConceptVipBannerDispatcher.decideBannerAction(hasForegroundActivity = true, systemNotified = false),
        )
        assertEquals(
            ConceptVipBannerAction.SHOW_BACKGROUND_OVERLAY,
            ConceptVipBannerDispatcher.decideBannerAction(
                hasForegroundActivity = false,
                systemNotified = true,
                allowHiddenFallback = false,
                canDrawOverlays = true,
                allowBackgroundOverlay = true,
            ),
        )
        assertEquals(
            ConceptVipBannerAction.SKIP,
            ConceptVipBannerDispatcher.decideBannerAction(
                hasForegroundActivity = false,
                systemNotified = true,
                allowHiddenFallback = false,
                canDrawOverlays = true,
                allowBackgroundOverlay = false,
            ),
        )
        assertEquals(
            ConceptVipBannerAction.QUEUE_FOR_RESUME,
            ConceptVipBannerDispatcher.decideBannerAction(
                hasForegroundActivity = false,
                systemNotified = false,
                allowHiddenFallback = true,
                canDrawOverlays = false,
            ),
        )
        assertEquals(
            ConceptVipBannerAction.SKIP,
            ConceptVipBannerDispatcher.decideBannerAction(
                hasForegroundActivity = false,
                systemNotified = true,
                allowHiddenFallback = true,
            ),
        )
        assertEquals(
            ConceptVipBannerAction.SKIP,
            ConceptVipBannerDispatcher.decideBannerAction(
                hasForegroundActivity = false,
                systemNotified = false,
                allowHiddenFallback = false,
            ),
        )
    }

    @Test
    fun bannerSpecSummarizesSuccessAndFailureWithoutCredentials() {
        val okSpec = ConceptVipBannerDispatcher.buildBannerSpec(listOf(outcome()))
        assertEquals("klauto-checkin-result", okSpec.id)
        assertTrue(okSpec.title.toString().contains("1/1 成功"))
        assertTrue(okSpec.content.toString().contains("2026-12-20 10:00:00"))
        assertFalse(okSpec.content.toString().contains("token="))

        val failSpec = ConceptVipBannerDispatcher.buildBannerSpec(
            listOf(outcome(success = false, vipEndTime = "", error = "token 过期或账号不存在")),
        )
        assertTrue(failSpec.title.toString().contains("0/1"))
        assertTrue(failSpec.content.toString().contains("token 过期或账号不存在"))
    }

    @Test
    fun sequencedLogBusOrdersAndDeduplicatesArchiveSnapshot() {
        val tempDir = Files.createTempDirectory("klauto-log-test").toFile()
        try {
            val archive = ConceptVipLogArchive(tempDir)
            val dayMs = Instant.parse("2026-12-13T04:00:00Z").toEpochMilli()
            val day = ConceptVipSchedulePolicy.businessDay(dayMs)
            ConceptVipLogBus.clearDay(archive, day)

            val (seq0, initial) = ConceptVipLogBus.loadTodayWithSeq(archive, day)
            assertTrue(initial.isEmpty())

            val seq1 = ConceptVipLogBus.record(archive, ConceptVipLogEvent.step("step-1", dayMs), dayMs)
            val seq2 = ConceptVipLogBus.record(archive, ConceptVipLogEvent.success("step-2", dayMs), dayMs)
            assertTrue(seq1 > seq0)
            assertTrue(seq2 > seq1)

            val (snapshotSeq, loaded) = ConceptVipLogBus.loadTodayWithSeq(archive, day)
            assertEquals(seq2, snapshotSeq)
            assertEquals(listOf("step-1", "step-2"), loaded.map { it.message })

            ConceptVipLogBus.clearDay(archive, day)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
