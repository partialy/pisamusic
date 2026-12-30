package cn.partialy.pm.ui.adaptive

import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import androidx.window.embedding.ActivityFilter
import androidx.window.embedding.ActivityRule
import androidx.window.embedding.DividerAttributes
import androidx.window.embedding.EmbeddingRule
import androidx.window.embedding.RuleController
import androidx.window.embedding.SplitAttributes
import androidx.window.embedding.SplitController
import cn.partialy.pm.activity.AccountAssistActivity
import cn.partialy.pm.activity.AccountProfileActivity
import cn.partialy.pm.activity.AppearanceSettingsActivity
import cn.partialy.pm.activity.ArtistAlbumDetailActivity
import cn.partialy.pm.activity.ArtistProfileActivity
import cn.partialy.pm.activity.ArtistSongBatchActivity
import cn.partialy.pm.activity.AudioAnalysisActivity
import cn.partialy.pm.activity.AudioEffectAdvancedActivity
import cn.partialy.pm.activity.AudioEffectModuleActivity
import cn.partialy.pm.activity.AudioEffectPresetEditActivity
import cn.partialy.pm.activity.AudioEffectsActivity
import cn.partialy.pm.activity.BluetoothLyricDevicesActivity
import cn.partialy.pm.activity.BluetoothLyricSettingsActivity
import cn.partialy.pm.activity.CacheManagementActivity
import cn.partialy.pm.activity.CloudMusicSearchActivity
import cn.partialy.pm.activity.CloudMusicSubmissionActivity
import cn.partialy.pm.activity.ConceptVipActivity
import cn.partialy.pm.activity.CredentialContributionLoginActivity
import cn.partialy.pm.activity.CustomSourceActivity
import cn.partialy.pm.activity.DataManagementActivity
import cn.partialy.pm.activity.DataSettingsActivity
import cn.partialy.pm.activity.DevDebugActivity
import cn.partialy.pm.activity.DiagnosticsSettingsActivity
import cn.partialy.pm.activity.DownloadManagementActivity
import cn.partialy.pm.activity.DownloadSettingsActivity
import cn.partialy.pm.activity.FavoriteArtistsActivity
import cn.partialy.pm.activity.FavoritePlaylistsActivity
import cn.partialy.pm.activity.FavoritesSyncSettingsActivity
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.FeedbackHistoryActivity
import cn.partialy.pm.activity.FullscreenWebContentActivity
import cn.partialy.pm.activity.ImArchivedConversationsActivity
import cn.partialy.pm.activity.ImChatActivity
import cn.partialy.pm.activity.ImConversationListActivity
import cn.partialy.pm.activity.LabsSettingsActivity
import cn.partialy.pm.activity.LanLinkActivity
import cn.partialy.pm.activity.ListeningFootprintActivity
import cn.partialy.pm.activity.LocalMainActivity
import cn.partialy.pm.activity.LocalMediaMatchActivity
import cn.partialy.pm.activity.LocalMusicActivity
import cn.partialy.pm.activity.LocalMusicEditActivity
import cn.partialy.pm.activity.LocalMusicScanActivity
import cn.partialy.pm.activity.LocalPlaylistDetailActivity
import cn.partialy.pm.activity.LocalPlaylistManagementActivity
import cn.partialy.pm.activity.LocalPlaylistSongManagementActivity
import cn.partialy.pm.activity.LockScreenSettingsActivity
import cn.partialy.pm.activity.LogCenterActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.LovedSongsManagementActivity
import cn.partialy.pm.activity.LovedSongsPlaylistActivity
import cn.partialy.pm.activity.LyricColorPresetsActivity
import cn.partialy.pm.activity.LyricSettingsActivity
import cn.partialy.pm.activity.MusicServicePlaylistDetailActivity
import cn.partialy.pm.activity.OnlinePlaylistBatchActivity
import cn.partialy.pm.activity.PermissionSettingsActivity
import cn.partialy.pm.activity.PlaybackCacheSongsActivity
import cn.partialy.pm.activity.PlaybackSettingsActivity
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.activity.PlayerSettingsActivity
import cn.partialy.pm.activity.PlayerThemeActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistEditActivity
import cn.partialy.pm.activity.PlaylistImportActivity
import cn.partialy.pm.activity.PlaylistManagementActivity
import cn.partialy.pm.activity.PortraitCaptureActivity
import cn.partialy.pm.activity.RankingDetailActivity
import cn.partialy.pm.activity.RankingNewAlbumsActivity
import cn.partialy.pm.activity.RankingWyArtistActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.ServiceInterceptActivity
import cn.partialy.pm.activity.SettingsActivity
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.activity.SidebarLoginActivity
import cn.partialy.pm.activity.SidebarSettingsActivity
import cn.partialy.pm.activity.SongCommentsActivity
import cn.partialy.pm.activity.SplashActivity
import cn.partialy.pm.activity.StatusBarLyricSettingsActivity
import cn.partialy.pm.activity.ThirdPartyAccountsActivity
import cn.partialy.pm.activity.ThirdPartyFavoritesActivity
import cn.partialy.pm.activity.ThirdPartyPlaylistImportActivity
import cn.partialy.pm.activity.WebContentActivity
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.activity.WyPlaylistLoginActivity
import cn.partialy.pm.activity.WyWebPlaylistLoginActivity
import cn.partialy.pm.activity.home.HomePlaylistExploreActivity
import cn.partialy.pm.activity.home.HomePlaylistListActivity
import cn.partialy.pm.activity.setting.SettingAboutActivity
import cn.partialy.pm.activity.setting.SettingAnnouncementsActivity
import cn.partialy.pm.nfc.ui.NfcCenterActivity
import cn.partialy.pm.nfc.ui.NfcWriteActivity
import cn.partialy.pm.notification.NotificationCenterActivity
import cn.partialy.pm.ui.imageeditor.PmImageEditorActivity

/**
 * 大屏 Activity Embedding 规则：
 * - 全站常规二级页面统一通过右侧 430dp 透明抽屉展开；
 * - 「联系作者 / 消息」采用单 Activity 内嵌 Fragment 的微信式左右双栏（不依赖系统 TaskFragment 分屏，杜绝闪屏与占位竞态）；
 * - 所有页面统一登记 `alwaysExpand`，防止厂商平行视界或系统分栏规则干扰抽屉与内部分栏。
 */
object PmActivityEmbedding {

    private const val TAG = "PmActivityEmbedding"
    internal const val SPLIT_DIVIDER_COLOR_LIGHT: Int = 0xFFE5EAF0.toInt()
    internal const val SPLIT_DIVIDER_COLOR_DARK: Int = 0xFF232834.toInt()

    internal fun resolveSplitDividerColor(isNight: Boolean): Int =
        if (isNight) SPLIT_DIVIDER_COLOR_DARK else SPLIT_DIVIDER_COLOR_LIGHT

    internal fun buildDividerAttributes(isNight: Boolean): DividerAttributes =
        DividerAttributes.FixedDividerAttributes.Builder()
            .setWidthDp(1)
            .setColor(resolveSplitDividerColor(isNight))
            .build()

    fun initialize(context: Context) {
        runCatching {
            val appContext = context.applicationContext
            val splitController = SplitController.getInstance(appContext)
            val supportStatus = splitController.splitSupportStatus
            if (supportStatus != SplitController.SplitSupportStatus.SPLIT_AVAILABLE) {
                return
            }
            val rules = buildRules(appContext)
            RuleController.getInstance(appContext).setRules(rules)
            runCatching {
                splitController.setSplitAttributesCalculator { params ->
                    val night = (params.parentConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                        Configuration.UI_MODE_NIGHT_YES
                    val defaults = params.defaultSplitAttributes
                    SplitAttributes.Builder()
                        .setSplitType(defaults.splitType)
                        .setLayoutDirection(defaults.layoutDirection)
                        .setDividerAttributes(buildDividerAttributes(night))
                        .build()
                }
            }
        }.onFailure { error ->
            Log.w(TAG, "初始化大屏窗口规则失败，回退默认模式: ${error.javaClass.simpleName}: ${error.message}", error)
        }
    }

    internal fun buildRules(context: Context): Set<EmbeddingRule> {
        val pkg = context.packageName
        fun component(clazz: Class<*>): ComponentName = ComponentName(pkg, clazz.name)

        val alwaysExpandActivities = listOf(
            ImConversationListActivity::class.java,
            ImChatActivity::class.java,
            ImArchivedConversationsActivity::class.java,
            PlaylistDetailActivity::class.java,
            WyPlaylistDetailActivity::class.java,
            MusicServicePlaylistDetailActivity::class.java,
            LocalPlaylistDetailActivity::class.java,
            PlaylistEditActivity::class.java,
            LocalPlaylistManagementActivity::class.java,
            LocalPlaylistSongManagementActivity::class.java,
            OnlinePlaylistBatchActivity::class.java,
            LovedSongsManagementActivity::class.java,
            PlaylistManagementActivity::class.java,
            SearchActivity::class.java,
            LovedSongsPlaylistActivity::class.java,
            ThirdPartyFavoritesActivity::class.java,
            FavoriteArtistsActivity::class.java,
            FavoritePlaylistsActivity::class.java,
            LocalMainActivity::class.java,
            LocalMusicActivity::class.java,
            LocalMusicScanActivity::class.java,
            LocalMusicEditActivity::class.java,
            LocalMediaMatchActivity::class.java,
            DownloadManagementActivity::class.java,
            ArtistProfileActivity::class.java,
            ArtistAlbumDetailActivity::class.java,
            ArtistSongBatchActivity::class.java,
            ListeningFootprintActivity::class.java,
            ShareDetailActivity::class.java,
            SongCommentsActivity::class.java,
            HomePlaylistExploreActivity::class.java,
            HomePlaylistListActivity::class.java,
            RankingDetailActivity::class.java,
            RankingWyArtistActivity::class.java,
            RankingNewAlbumsActivity::class.java,
            CloudMusicSearchActivity::class.java,
            CloudMusicSubmissionActivity::class.java,
            AccountProfileActivity::class.java,
            ThirdPartyAccountsActivity::class.java,
            ThirdPartyPlaylistImportActivity::class.java,
            PlaylistImportActivity::class.java,
            SidebarLoginActivity::class.java,
            SidebarSettingsActivity::class.java,
            SettingsActivity::class.java,
            NotificationCenterActivity::class.java,
            FeedbackActivity::class.java,
            LanLinkActivity::class.java,
            SettingAnnouncementsActivity::class.java,
            SettingAboutActivity::class.java,
            DownloadSettingsActivity::class.java,
            DataManagementActivity::class.java,
            WebContentActivity::class.java,
            PlayerActivity::class.java,
            SplashActivity::class.java,
            LoginActivity::class.java,
            AccountAssistActivity::class.java,
            ServiceInterceptActivity::class.java,
            PmImageEditorActivity::class.java,
            PortraitCaptureActivity::class.java,
            FullscreenWebContentActivity::class.java,
            WyPlaylistLoginActivity::class.java,
            WyWebPlaylistLoginActivity::class.java,
            CredentialContributionLoginActivity::class.java,
            ConceptVipActivity::class.java,
            PlaybackSettingsActivity::class.java,
            AudioEffectsActivity::class.java,
            AudioEffectAdvancedActivity::class.java,
            AudioEffectModuleActivity::class.java,
            AudioEffectPresetEditActivity::class.java,
            LyricSettingsActivity::class.java,
            LockScreenSettingsActivity::class.java,
            cn.partialy.pm.lockscreen.LockScreenActivity::class.java,
            StatusBarLyricSettingsActivity::class.java,
            BluetoothLyricSettingsActivity::class.java,
            BluetoothLyricDevicesActivity::class.java,
            LyricColorPresetsActivity::class.java,
            AppearanceSettingsActivity::class.java,
            PlayerSettingsActivity::class.java,
            PlayerThemeActivity::class.java,
            DataSettingsActivity::class.java,
            FavoritesSyncSettingsActivity::class.java,
            CacheManagementActivity::class.java,
            PlaybackCacheSongsActivity::class.java,
            DiagnosticsSettingsActivity::class.java,
            LogCenterActivity::class.java,
            LabsSettingsActivity::class.java,
            CustomSourceActivity::class.java,
            AudioAnalysisActivity::class.java,
            PermissionSettingsActivity::class.java,
            FeedbackHistoryActivity::class.java,
            DevDebugActivity::class.java,
            NfcCenterActivity::class.java,
            NfcWriteActivity::class.java,
            cn.partialy.pm.recognition.SongRecognitionActivity::class.java,
        )

        val alwaysExpandRule = ActivityRule.Builder(
            alwaysExpandActivities.map { ActivityFilter(component(it), null) }.toSet(),
        )
            .setTag("pm_always_expand")
            .setAlwaysExpand(true)
            .build()

        return linkedSetOf(alwaysExpandRule)
    }
}
