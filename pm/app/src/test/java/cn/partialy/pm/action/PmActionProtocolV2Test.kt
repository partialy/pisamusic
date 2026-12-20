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

        val validSetting = PmActionProtocol.parse("pm://action/open_setting?section=appearance&item=splash_color_scheme")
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
            PmActionProtocol.parse("pm://action/open_setting?section=download&item=splash_color_scheme")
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
        assertTrue(PmSettingActionRouter.supports("appearance", "splash_color_scheme"))
        assertTrue(PmSettingActionRouter.supports("appearance", "header_feather_height"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "custom_source"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "nfc_center"))
        assertTrue(PmSettingActionRouter.supports("diagnostics", "fault_report"))

        val searchKgLite = PmActionProtocol.parse("pm://action/search?keyword=%E7%A8%BB%E9%A6%99&source=kg-lite")
        assertEquals("kg-lite", searchKgLite.params["source"])
        assertTrue(PmActionProtocol.supports(searchKgLite, "android"))
        assertTrue(PmActionProtocol.supports(searchKgLite, "desktop"))
        assertFalse(PmSettingActionRouter.supports("download", "splash_color_scheme"))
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

    @Test
    fun appeal20028RegisteredAndSupportsCamelCaseParamsAndUiStates() {
        val uri = "pm://action/appeal_20028?credentialId=cred-abc_1&notificationId=notif-xyz_2"
        val parsed = PmActionProtocol.parse(uri)
        assertEquals("appeal_20028", parsed.operation)
        assertEquals("cred-abc_1", parsed.params["credentialId"])
        assertEquals("notif-xyz_2", parsed.params["notificationId"])
        assertTrue(PmActionProtocol.supports(parsed, "android"))
        assertTrue(PmActionProtocol.supports(parsed, "desktop"))
        assertTrue(PmActionRegistry.isRegisteredOperation("appeal_20028"))
        assertTrue(cn.partialy.pm.pmdoc.PmDocParser.isAndroidActionSupportedUri(uri))

        val legacyUri = "pm://action/appeal_20028?credentialId=cred-legacy"
        val legacyParsed = PmActionProtocol.parse(legacyUri)
        assertEquals("cred-legacy", legacyParsed.params["credentialId"])
        assertFalse(legacyParsed.params.containsKey("notificationId"))
        assertTrue(cn.partialy.pm.pmdoc.PmDocParser.isAndroidActionSupportedUri(legacyUri))

        // 通用状态解析：待执行 / 执行中 / 已完成 / 已失效 / 旧服务端兼容
        val pending = PmActionStateResolver.resolve(uri, "重新校验并启用", emptyMap())
        assertFalse(pending.isDisabled)
        assertEquals("重新校验并启用", pending.label)

        val executing = PmActionStateResolver.resolve(
            uri,
            "重新校验并启用",
            mapOf(uri to PmActionUiState(status = PmActionUiState.STATUS_EXECUTING, label = "正在校验…", executable = false)),
        )
        assertTrue(executing.isDisabled)
        assertTrue(executing.isExecuting)
        assertEquals("正在校验…", executing.label)

        val completed = PmActionStateResolver.resolve(
            uri,
            "重新校验并启用",
            mapOf(uri to PmActionUiState(status = PmActionUiState.STATUS_COMPLETED, label = "已启用", executable = false)),
        )
        assertTrue(completed.isDisabled)
        assertTrue(completed.isCompleted)
        assertEquals("已启用", completed.label)

        val expired = PmActionStateResolver.resolve(
            uri,
            "重新校验并启用",
            mapOf(uri to PmActionUiState(status = PmActionUiState.STATUS_EXPIRED, label = "已失效", executable = false)),
        )
        assertTrue(expired.isDisabled)
        assertTrue(expired.isExpired)
        assertEquals("已失效", expired.label)

        val legacyCompat = PmActionStateResolver.resolve(
            legacyUri,
            "重新校验并启用",
            emptyMap(),
            legacyStatus = "completed",
            legacyLabel = "已启用",
        )
        assertTrue(legacyCompat.isDisabled)
        assertEquals("已启用", legacyCompat.label)

        // 普通导航动作不受旧 actionStatus 影响
        val navCompat = PmActionStateResolver.resolve(
            "pm://action/open_page?page=credential_contribution&tab=mine",
            "前往萤火计划",
            emptyMap(),
            legacyStatus = "completed",
            legacyLabel = "已启用",
        )
        assertFalse(navCompat.isDisabled)
        assertEquals("前往萤火计划", navCompat.label)

        // 终态错误码映射
        assertEquals(
            PmActionUiState.STATUS_COMPLETED,
            Appeal20028ActionHandler.terminalStateForErrorCode("appeal_20028:c1", "ACTION_ALREADY_COMPLETED")?.status,
        )
        assertEquals(
            PmActionUiState.STATUS_EXPIRED,
            Appeal20028ActionHandler.terminalStateForErrorCode("appeal_20028:c1", "ACTION_EXPIRED")?.status,
        )
        assertEquals(
            null,
            Appeal20028ActionHandler.terminalStateForErrorCode("appeal_20028:c1", "APPEAL_RATE_LIMITED"),
        )
    }
}
