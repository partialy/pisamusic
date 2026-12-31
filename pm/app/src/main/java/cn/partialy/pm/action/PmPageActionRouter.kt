package cn.partialy.pm.action

import android.app.Activity
import android.content.Intent
import cn.partialy.pm.BuildConfig
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.activity.*
import cn.partialy.pm.activity.home.HomePlaylistExploreActivity
import cn.partialy.pm.activity.setting.SettingAboutActivity
import cn.partialy.pm.activity.setting.SettingAnnouncementsActivity
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.nfc.ui.NfcCenterActivity
import cn.partialy.pm.ui.cloudmusic.submission.CloudMusicSubmissionSection
import cn.partialy.pm.ui.dialog.RedemptionCodeBottomSheet
import cn.partialy.pm.ui.discover.nativeui.DiscoverNativeFragment

internal object PmPageActionRouter {

    private val pages: Map<String, (PmActionDispatcher.Context, Map<String, String>) -> Unit> = mapOf(
        "home" to { ctx, p ->
            if (p["tab"] == "fm") {
                MainActivity.openNavigation(
                    ctx.activity,
                    MainNavigationRequest(destination = MainTopLevelDestination.FM),
                )
            } else {
                val tab = when (p["tab"]) {
                    "ranking" -> 1
                    "cloud" -> {
                        if (!MusicSourceRuntime.guardModule(ctx.activity, "cloud_music")) return@to
                        2
                    }
                    "playlist_square" -> 3
                    "recommend" -> 0
                    else -> null
                }
                MainActivity.openNavigation(
                    ctx.activity,
                    MainNavigationRequest(destination = MainTopLevelDestination.HOME, homeTab = tab),
                )
            }
        },
        "fm" to { ctx, p ->
            val tab = when (p["tab"]) {
                "kg", "k", "0" -> 0
                "wy", "y", "1" -> 1
                "qq", "q", "2" -> 2
                else -> null
            }
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.FM, fmTab = tab),
            )
        },
        "roam" to { ctx, p ->
            val tab = when (p["tab"]) {
                "roam", "turntable", "0" -> 0
                "radio", "1" -> 1
                "rank", "2" -> 2
                else -> null
            }
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.ROAM, roamTab = tab),
            )
        },
        "discover" to { ctx, p ->
            val tab = when (p["tab"]) {
                "feed" -> DiscoverNativeFragment.TAB_FEED
                "checkin" -> DiscoverNativeFragment.TAB_CHECKIN
                "faq" -> DiscoverNativeFragment.TAB_FAQ
                else -> null
            }
            if (tab == null && ctx.openDiscover != null) {
                ctx.openDiscover.invoke()
            } else {
                MainActivity.openNavigation(
                    ctx.activity,
                    MainNavigationRequest(destination = MainTopLevelDestination.DISCOVER, discoverTab = tab),
                )
            }
        },
        "mine" to { ctx, p ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.MINE, mineTabKey = p["tab"]),
            )
        },
        "library" to { ctx, _ ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.MINE),
            )
        },
        "search" to { ctx, _ -> SearchActivity.start(ctx.activity) },
        "player" to { ctx, _ ->
            val baseAct = ctx.activity as? cn.partialy.pm.activity.base.BaseActivity
            if (baseAct == null || !baseAct.openEmbeddedPlayer()) {
                ctx.activity.startActivity(PlayerLaunchRequest.createIntent(ctx.activity))
            }
        },
        "announcements" to { ctx, _ -> launch(ctx.activity, SettingAnnouncementsActivity::class.java) },
        "notifications" to { ctx, _ ->
            if (AccountSessionStore.read(ctx.activity).loggedIn) {
                cn.partialy.pm.notification.NotificationCenterActivity.start(ctx.activity)
            } else {
                LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            }
        },
        "contact_author" to { ctx, _ ->
            if (!MusicSourceRuntime.guardModule(ctx.activity, "contact_author")) return@to
            if (AccountSessionStore.read(ctx.activity).loggedIn) {
                ImConversationListActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            } else {
                LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            }
        },
        "profile" to { ctx, _ ->
            if (AccountSessionStore.read(ctx.activity).loggedIn) {
                AccountProfileActivity.start(ctx.activity)
            } else {
                LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            }
        },
        "edit_profile" to { ctx, _ ->
            if (AccountSessionStore.read(ctx.activity).loggedIn) {
                AccountProfileActivity.start(ctx.activity)
            } else {
                LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            }
        },
        "login" to { ctx, _ -> LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer) },
        "register" to { ctx, _ -> AccountAssistActivity.start(ctx.activity, AccountAssistActivity.MODE_REGISTER) },
        "reset_password" to { ctx, _ -> AccountAssistActivity.start(ctx.activity, AccountAssistActivity.MODE_RESET) },
        "feedback" to { ctx, _ ->
            if (MusicSourceRuntime.guardModule(ctx.activity, "feedback")) {
                FeedbackActivity.start(ctx.activity)
            }
        },
        "about" to { ctx, _ -> launch(ctx.activity, SettingAboutActivity::class.java) },
        "checkin" to { ctx, _ ->
            if (!MusicSourceRuntime.guardModule(ctx.activity, "checkin")) return@to
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(
                    destination = MainTopLevelDestination.DISCOVER,
                    discoverTab = DiscoverNativeFragment.TAB_CHECKIN,
                ),
            )
        },
        "faq" to { ctx, _ ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(
                    destination = MainTopLevelDestination.DISCOVER,
                    discoverTab = DiscoverNativeFragment.TAB_FAQ,
                ),
            )
        },
        "listening_footprint" to { ctx, _ -> ListeningFootprintActivity.start(ctx.activity) },
        "lan_link" to { ctx, _ -> LanLinkActivity.start(ctx.activity) },
        "concept_vip" to { ctx, _ ->
            val session = AccountSessionStore.read(ctx.activity)
            if (!session.loggedIn || session.token.isBlank()) {
                cn.partialy.pm.ui.message.PmMessage.warning(ctx.activity, "请先登录后使用")
                LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            } else if (MusicSourceRuntime.guardModule(ctx.activity, "kl_auto")) {
                ConceptVipActivity.start(ctx.activity)
            }
        },
        "ranking" to { ctx, _ ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.HOME, homeTab = 1),
            )
        },
        "cloud_music" to { ctx, _ ->
            if (!MusicSourceRuntime.guardModule(ctx.activity, "cloud_music")) return@to
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.HOME, homeTab = 2),
            )
        },
        "playlist_square" to { ctx, _ ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.HOME, homeTab = 3),
            )
        },
        "playlist_explore" to { ctx, _ -> HomePlaylistExploreActivity.start(ctx.activity) },
        "recommend_playlists" to { ctx, _ ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.HOME, homeTab = 3),
            )
        },
        "recommend_songs" to { ctx, _ ->
            MainActivity.openNavigation(
                ctx.activity,
                MainNavigationRequest(destination = MainTopLevelDestination.HOME, homeTab = 0),
            )
        },
        "personal_cloud" to { ctx, _ -> LocalMusicActivity.start(ctx.activity, LocalMusicActivity.TAB_CLOUD) },
        "downloads" to { ctx, _ -> DownloadManagementActivity.start(ctx.activity) },
        "local_music" to { ctx, p ->
            val tab = if (p["tab"] == "cloud") LocalMusicActivity.TAB_CLOUD else LocalMusicActivity.TAB_LOCAL
            val act = ctx.activity
            if (act is LocalMainActivity && tab == LocalMusicActivity.TAB_LOCAL) {
                act.setToolsOpen(false)
            } else {
                LocalMusicActivity.start(act, tab)
            }
        },
        "favorites" to { ctx, _ -> LovedSongsPlaylistActivity.start(ctx.activity) },
        "favorite_playlists" to { ctx, _ -> FavoritePlaylistsActivity.start(ctx.activity) },
        "favorite_artists" to { ctx, _ -> FavoriteArtistsActivity.start(ctx.activity) },
        "kg_account" to { ctx, _ -> PlaylistImportActivity.start(ctx.activity, SongType.KG) },
        "wy_account" to { ctx, _ -> PlaylistImportActivity.start(ctx.activity, SongType.WY) },
        "playlist_management" to { ctx, _ -> PlaylistManagementActivity.start(ctx.activity) },
        "local_playlist_management" to { ctx, _ -> LocalPlaylistManagementActivity.start(ctx.activity) },
        "favorites_management" to { ctx, _ -> LovedSongsManagementActivity.start(ctx.activity) },
        "third_party_playlist_import" to { ctx, _ -> ThirdPartyPlaylistImportActivity.start(ctx.activity) },
        "cloud_music_submission" to { ctx, p ->
            if (!MusicSourceRuntime.guardModule(ctx.activity, "cloud_music")) return@to
            val section = if (p["tab"] == "history") {
                CloudMusicSubmissionSection.HISTORY
            } else {
                CloudMusicSubmissionSection.SUBMIT
            }
            CloudMusicSubmissionActivity.start(ctx.activity, section)
        },
        "credential_contribution" to { ctx, p ->
            if (!MusicSourceRuntime.guardModule(ctx.activity, "firefly")) return@to
            val tab = when (p["tab"]) {
                "mine" -> CredentialContributionLoginActivity.TAB_MINE
                "rewards" -> CredentialContributionLoginActivity.TAB_REWARDS
                else -> CredentialContributionLoginActivity.TAB_LEADERBOARD
            }
            CredentialContributionLoginActivity.start(ctx.activity, tab)
        },
        "redemption" to { ctx, _ ->
            if (MusicSourceRuntime.guardModule(ctx.activity, "redemption")) {
                RedemptionCodeBottomSheet.show(ctx.activity, ctx.onOverlayDismiss)
            }
        },
        "feedback_history" to { ctx, _ -> FeedbackHistoryActivity.start(ctx.activity) },
        "cached_songs" to { ctx, _ -> PlaybackCacheSongsActivity.start(ctx.activity) },
        "local_media_match" to { ctx, _ ->
            if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) {
                throw PmActionException("UNSUPPORTED_PLATFORM", "当前版本未启用本地批量匹配")
            }
            LocalMediaMatchActivity.open(ctx.activity)
        },
        "local_music_scan" to { ctx, _ -> LocalMusicScanActivity.start(ctx.activity) },
        "custom_source" to { ctx, _ ->
            if (MusicSourceRuntime.guardModule(ctx.activity, "custom_source")) {
                launch(ctx.activity, CustomSourceActivity::class.java)
            }
        },
        "audio_analysis" to { ctx, _ -> AudioAnalysisActivity.start(ctx.activity) },
        "nfc_center" to { ctx, _ -> NfcCenterActivity.start(ctx.activity) },
        "log_center" to { ctx, _ -> LogCenterActivity.start(ctx.activity) },
        "dev_debug" to { ctx, _ ->
            if (!BuildConfig.DEBUG) {
                throw PmActionException("UNSUPPORTED_PLATFORM", "仅调试版本支持开发者调试页")
            }
            launch(ctx.activity, DevDebugActivity::class.java)
        },
        "settings" to { ctx, _ -> SettingsActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer) },
        "account_settings" to { ctx, _ ->
            if (AccountSessionStore.read(ctx.activity).loggedIn) {
                AccountProfileActivity.start(ctx.activity)
            } else {
                LoginActivity.start(ctx.activity, preferDrawer = ctx.preferDrawer)
            }
        },
        "playback_settings" to { ctx, _ -> PlaybackSettingsActivity.start(ctx.activity) },
        "download_settings" to { ctx, _ -> DownloadSettingsActivity.start(ctx.activity) },
        "appearance_settings" to { ctx, _ -> AppearanceSettingsActivity.start(ctx.activity) },
        "player_settings" to { ctx, _ -> PlayerSettingsActivity.start(ctx.activity) },
        "lyric_settings" to { ctx, _ -> LyricSettingsActivity.start(ctx.activity) },
        "lyric_color_presets" to { ctx, _ -> LyricColorPresetsActivity.start(ctx.activity) },
        "status_bar_lyric" to { ctx, _ -> StatusBarLyricSettingsActivity.start(ctx.activity) },
        "lock_screen_lyric" to { ctx, _ -> LockScreenSettingsActivity.start(ctx.activity) },
        "bluetooth_lyric" to { ctx, _ -> BluetoothLyricSettingsActivity.start(ctx.activity) },
        "bluetooth_lyric_devices" to { ctx, _ -> BluetoothLyricDevicesActivity.start(ctx.activity) },
        "player_theme" to { ctx, p ->
            val tab = when (p["tab"]) {
                "refreshed" -> PlayerThemeActivity.TAB_REFRESHED
                "classic" -> PlayerThemeActivity.TAB_CLASSIC
                "custom" -> PlayerThemeActivity.TAB_CUSTOM
                else -> null
            }
            PlayerThemeActivity.start(ctx.activity, tab)
        },
        "audio_effects" to { ctx, _ -> AudioEffectsActivity.start(ctx.activity) },
        "basic_audio_effects" to { ctx, _ -> AudioEffectModuleActivity.start(ctx.activity, DspControlPage.BASIC) },
        "advanced_audio_effects" to { ctx, _ -> AudioEffectAdvancedActivity.start(ctx.activity) },
        "audio_effect_peq" to { ctx, _ -> AudioEffectModuleActivity.start(ctx.activity, DspControlPage.PEQ) },
        "audio_effect_tone" to { ctx, _ -> AudioEffectModuleActivity.start(ctx.activity, DspControlPage.TONE) },
        "audio_effect_spatial" to { ctx, _ -> AudioEffectModuleActivity.start(ctx.activity, DspControlPage.SPATIAL) },
        "audio_effect_reverb" to { ctx, _ -> AudioEffectModuleActivity.start(ctx.activity, DspControlPage.REVERB) },
        "audio_effect_output" to { ctx, _ -> AudioEffectModuleActivity.start(ctx.activity, DspControlPage.OUTPUT) },
        "audio_effect_presets" to { ctx, _ -> AudioEffectPresetEditActivity.start(ctx.activity) },
        "cache_management" to { ctx, _ -> CacheManagementActivity.start(ctx.activity) },
        "data_management" to { ctx, _ -> DataSettingsActivity.start(ctx.activity) },
        "favorites_sync" to { ctx, _ -> FavoritesSyncSettingsActivity.start(ctx.activity) },
        "third_party_accounts" to { ctx, _ -> ThirdPartyAccountsActivity.start(ctx.activity) },
        "labs_settings" to { ctx, _ -> LabsSettingsActivity.start(ctx.activity) },
        "diagnostics_settings" to { ctx, _ -> DiagnosticsSettingsActivity.start(ctx.activity) },
        "permission_settings" to { ctx, _ -> PermissionSettingsActivity.start(ctx.activity) },
    )

    fun supports(page: String?): Boolean {
        if (page == null) return false
        if (page == "local_media_match" && !ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) return false
        if (page == "dev_debug" && !BuildConfig.DEBUG) return false
        return pages.containsKey(page)
    }

    fun execute(ctx: PmActionDispatcher.Context, params: Map<String, String>) {
        val page = params.getValue("page")
        val handler = pages[page] ?: throw PmActionException("UNSUPPORTED_PLATFORM", "当前环境不支持该页面")
        handler(ctx, params)
    }

    private fun launch(activity: Activity, page: Class<out Activity>) {
        AppActivityTransitions.startConfiguredPage(activity, Intent(activity, page))
    }
}
