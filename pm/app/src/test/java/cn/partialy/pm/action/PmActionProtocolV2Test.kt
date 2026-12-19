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
        assertTrue(PmPageActionRouter.supports("contact_author"))
        assertTrue(PmPageActionRouter.supports("lan_link"))
        assertTrue(PmPageActionRouter.supports("custom_source"))
        assertTrue(PmPageActionRouter.supports("audio_effects"))
        assertTrue(PmPageActionRouter.supports("basic_audio_effects"))
        assertTrue(PmPageActionRouter.supports("audio_effect_peq"))
        assertTrue(PmPageActionRouter.supports("audio_effect_presets"))
        assertTrue(PmPageActionRouter.supports("labs_settings"))
        assertTrue(PmPageActionRouter.supports("audio_analysis"))
        assertTrue(PmPageActionRouter.supports("nfc_center"))
        assertTrue(PmPageActionRouter.supports("diagnostics_settings"))
        assertTrue(PmPageActionRouter.supports("log_center"))
        assertTrue(PmPageActionRouter.supports("kg_account"))
        assertTrue(PmPageActionRouter.supports("wy_account"))
        assertTrue(PmPageActionRouter.supports("feedback"))
        assertTrue(PmPageActionRouter.supports("register"))
        assertTrue(PmPageActionRouter.supports("reset_password"))
        assertTrue(PmPageActionRouter.supports("playlist_explore"))
        assertTrue(PmPageActionRouter.supports("permission_settings"))
        assertTrue(PmPageActionRouter.supports("status_bar_lyric"))
        assertFalse(PmPageActionRouter.supports("shortcut_settings"))
        assertFalse(PmPageActionRouter.supports("desktop_lyric_settings"))
        assertFalse(PmPageActionRouter.supports("nonexistent_page"))

        assertTrue(PmSettingActionRouter.supports("playback", "audio_coexistence"))
        assertTrue(PmSettingActionRouter.supports("playback", "keep_screen_on"))
        assertTrue(PmSettingActionRouter.supports("download", "folder_access"))
        assertTrue(PmSettingActionRouter.supports("download", "write_lyrics"))
        assertTrue(PmSettingActionRouter.supports("appearance", "layout_mode"))
        assertTrue(PmSettingActionRouter.supports("appearance", "header_feather_height"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "custom_source"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "nfc_center"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "fault_report"))

        val searchKgLite = PmActionProtocol.parse("pm://action/search?keyword=%E7%A8%BB%E9%A6%99&source=kg-lite")
        assertEquals("kg-lite", searchKgLite.params["source"])
        assertTrue(PmActionProtocol.supports(searchKgLite, "android"))
        assertTrue(PmActionProtocol.supports(searchKgLite, "desktop"))
        assertFalse(PmSettingActionRouter.supports("download", "layout_mode"))
        assertFalse(PmSettingActionRouter.supports("appearance", "perf_panel"))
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
