package cn.partialy.pm

import android.app.Application
import cn.partialy.pm.ui.message.PmMessage
import androidx.appcompat.app.AppCompatDelegate
import cn.partialy.pm.logging.PmLogger
import cn.partialy.pm.logging.PmLoggerRuntime
import cn.partialy.pm.logging.cleanup.LogRetentionManager
import cn.partialy.pm.logging.migration.LegacyLogMigrator
import cn.partialy.pm.network.auth.TokenManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.utils.DownloadManager
import cn.partialy.pm.utils.GlobalExceptionHandler
import cn.partialy.pm.utils.SettingsPrefs
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class App : Application() {

    @Inject
    lateinit var configManager: ConfigManager

    @Inject
    lateinit var serviceDiscoveryManager: cn.partialy.pm.network.discovery.ServiceDiscoveryManager

    @Inject lateinit var loveManager: cn.partialy.pm.utils.loveUtil.LoveManager
    @Inject lateinit var pmLogger: PmLogger
    @Inject lateinit var legacyLogMigrator: LegacyLogMigrator
    @Inject lateinit var logRetentionManager: LogRetentionManager

    override fun onCreate() {
        super.onCreate()
        MusicSourceRuntime.bind(configManager::getRuntimeBootstrapState, configManager::isLocalMode)
        serviceDiscoveryManager.prepareCachedOriginSync()
        configManager.restoreCachedRuntimeIfNeeded()
        loveManager.preloadFromDiskAsync()
        PmMessage.init(this)
        cn.partialy.pm.ui.dialog.GuestPlaybackQuotaDialog.install(this)
        TokenManager.init(this)
        cn.partialy.pm.network.auth.AccountSessionStore.onLibraryAccountChanged {
            cn.partialy.pm.playlistcover.PlaylistCoverWork.request(this,replace=true)
            val token = cn.partialy.pm.network.auth.AccountSessionStore.read(this).token.ifBlank { null }
            configManager.refreshUserPermissionsInBackground(token)
        }
        cn.partialy.pm.playlistcover.PlaylistCoverWork.request(this,replace=true)
        SettingsPrefs.applyAutoAudioCacheIfNeeded(this)
        AppCompatDelegate.setDefaultNightMode(
            SettingsPrefs.toNightMode(SettingsPrefs.getThemeMode(this)),
        )
        GlobalExceptionHandler.init(this, BuildConfig.DEBUG)
        PmLoggerRuntime.bind(pmLogger)
        legacyLogMigrator.startAsync()
        logRetentionManager.scheduleMaintenance()
        DownloadManager.getInstance(applicationContext)
    }
}
