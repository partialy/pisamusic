package cn.partialy.pm.action

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PmActionProtocolV2Test {

    @Test
    fun parseAndValidateParamConstraints() {
        val validHomeTab = PmActionProtocol.parse("pm://action/open_page?page=home&tab=cloud")
        assertEquals("open_page", validHomeTab.operation)
        assertEquals("home", validHomeTab.params["page"])
        assertEquals("cloud", validHomeTab.params["tab"])
        assertTrue(PmActionProtocol.supports(validHomeTab, "android"))
        assertTrue(PmActionProtocol.supports(validHomeTab, "desktop"))

        val validSetting = PmActionProtocol.parse("pm://action/open_setting?section=appearance&item=layout_mode")
        assertEquals("open_setting", validSetting.operation)
        assertTrue(PmActionProtocol.supports(validSetting, "android"))
        assertFalse(PmActionProtocol.supports(validSetting, "desktop"))

        val validFaq = PmActionProtocol.parse("pm://action/open_faq?id=123")
        assertEquals("open_faq", validFaq.operation)
        assertEquals("123", validFaq.params["id"])
        assertTrue(PmActionProtocol.supports(validFaq, "android"))
        assertTrue(PmActionProtocol.supports(validFaq, "desktop"))

        assertThrows(PmActionException::class.java) {
            PmActionProtocol.parse("pm://action/open_page?page=download_settings&tab=faq")
        }
        assertThrows(PmActionException::class.java) {
            PmActionProtocol.parse("pm://action/open_setting?section=download&item=layout_mode")
        }
        assertThrows(PmActionException::class.java) {
            PmActionProtocol.parse("pm://action/open_faq?id=bad/id")
        }
    }

    @Test
    fun pageAndSettingRoutersCoverV2Targets() {
        assertTrue(PmPageActionRouter.supports("home"))
        assertTrue(PmPageActionRouter.supports("audio_effects"))
        assertTrue(PmPageActionRouter.supports("permission_settings"))
        assertTrue(PmPageActionRouter.supports("status_bar_lyric"))
        assertFalse(PmPageActionRouter.supports("nonexistent_page"))

        assertTrue(PmSettingActionRouter.supports("playback", "audio_coexistence"))
        assertTrue(PmSettingActionRouter.supports("download", "folder_access"))
        assertTrue(PmSettingActionRouter.supports("appearance", "layout_mode"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "nfc_center"))
        assertFalse(PmSettingActionRouter.supports("download", "layout_mode"))
    }

    @Test
    fun overlayCoordinatorDistinguishesOverlayAndNavigationActions() {
        val overlayDialog = PmActionBinding("pm://action/open_dialog?dialog=checkin_history")
        assertTrue(PmActionOverlayCoordinator.isOverlayAction(overlayDialog))
        assertFalse(PmActionOverlayCoordinator.shouldConfirmAnnouncementAfterAction(overlayDialog))

        val overlayPage = PmActionBinding("pm://action/open_page?page=redemption")
        assertTrue(PmActionOverlayCoordinator.isOverlayAction(overlayPage))
        assertFalse(PmActionOverlayCoordinator.shouldConfirmAnnouncementAfterAction(overlayPage))

        val navSetting = PmActionBinding("pm://action/open_setting?section=download&item=folder_access")
        assertFalse(PmActionOverlayCoordinator.isOverlayAction(navSetting))
        assertTrue(PmActionOverlayCoordinator.shouldConfirmAnnouncementAfterAction(navSetting))

        val navFaq = PmActionBinding("pm://action/open_faq?id=42")
        assertFalse(PmActionOverlayCoordinator.isOverlayAction(navFaq))
        assertTrue(PmActionOverlayCoordinator.shouldConfirmAnnouncementAfterAction(navFaq))
    }
}
