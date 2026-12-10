package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityFavoritesSyncSettingsBinding
import cn.partialy.pm.databinding.ActivityFavoritesSyncSettingsRefreshedBinding
import cn.partialy.pm.model.AccountUser
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.sync.SyncManager
import cn.partialy.pm.sync.SyncOutboxStore
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.SettingsBandController
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import coil.load
import coil.transform.CircleCropTransformation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * 收藏与同步：展示账号画像、2×2 语义数据概览及云端同步控制。
 */
@AndroidEntryPoint
class FavoritesSyncSettingsActivity : BaseActivity() {

    @Inject lateinit var syncManager: SyncManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var configManager: ConfigManager

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var band: SettingsBandController? = null
    private var classicBinding: ActivityFavoritesSyncSettingsBinding? = null
    private var refreshedBinding: ActivityFavoritesSyncSettingsRefreshedBinding? = null
    private var isSyncing = false

    private class SyncViews(
        val containerLoggedIn: View,
        val containerNotLoggedIn: View,
        val accountNickname: TextView,
        val accountSubtitle: TextView,
        val vipBadge: View,
        val contributorBadge: TextView,
        val growthCard: android.widget.FrameLayout,
        val avatarImageView: ImageView,
        val overviewLovedCount: TextView,
        val overviewPlaylistCount: TextView,
        val overviewPendingOpsCount: TextView,
        val overviewSyncVersion: TextView,
        val btnImportUnassociated: View,
        val importDivider: View?,
        val btnSyncNow: TextView,
        val btnGoLogin: View,
        val lastSyncTimeText: TextView,
        val syncStatusText: TextView,
    )

    private lateinit var views: SyncViews
    private var growthRefresh: kotlinx.coroutines.Job? = null
    private var displayRevision = 0L
    private var displayedAccountId: String? = null
    private val accountChangeListener: () -> Unit = { runOnUiThread { if (!isDestroyed && ::views.isInitialized) { refreshDisplay(); refreshGrowth() } } }

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val rb = ActivityFavoritesSyncSettingsRefreshedBinding.inflate(layoutInflater)
            refreshedBinding = rb
            setContentView(rb.root)
            views = SyncViews(
                containerLoggedIn = rb.containerLoggedIn,
                containerNotLoggedIn = rb.containerNotLoggedIn,
                accountNickname = rb.accountNickname,
                accountSubtitle = rb.accountSubtitle,
                vipBadge = rb.vipBadge,
                contributorBadge = rb.contributorBadge,
                growthCard = rb.contributorGrowthCard,
                avatarImageView = rb.avatarImageView,
                overviewLovedCount = rb.overviewLovedCount,
                overviewPlaylistCount = rb.overviewPlaylistCount,
                overviewPendingOpsCount = rb.overviewPendingOpsCount,
                overviewSyncVersion = rb.overviewSyncVersion,
                btnImportUnassociated = rb.btnImportUnassociated,
                importDivider = rb.importUnassociatedDivider,
                btnSyncNow = rb.btnSyncNow,
                btnGoLogin = rb.btnGoLogin,
                lastSyncTimeText = rb.lastSyncTimeText,
                syncStatusText = rb.syncStatusText,
            )
        } else {
            val cb = ActivityFavoritesSyncSettingsBinding.inflate(layoutInflater)
            classicBinding = cb
            setContentView(cb.root)
            views = SyncViews(
                containerLoggedIn = cb.containerLoggedIn,
                containerNotLoggedIn = cb.containerNotLoggedIn,
                accountNickname = cb.accountNickname,
                accountSubtitle = cb.accountSubtitle,
                vipBadge = cb.vipBadge,
                contributorBadge = cb.contributorBadge,
                growthCard = cb.contributorGrowthCard,
                avatarImageView = cb.avatarImageView,
                overviewLovedCount = cb.overviewLovedCount,
                overviewPlaylistCount = cb.overviewPlaylistCount,
                overviewPendingOpsCount = cb.overviewPendingOpsCount,
                overviewSyncVersion = cb.overviewSyncVersion,
                btnImportUnassociated = cb.btnImportUnassociated,
                importDivider = null,
                btnSyncNow = cb.btnSyncNow,
                btnGoLogin = cb.btnGoLogin,
                lastSyncTimeText = cb.lastSyncTimeText,
                syncStatusText = cb.syncStatusText,
            )
        }
        super.onCreate(savedInstanceState)

        refreshedBinding?.let { rb ->
            band = SettingsBandController(this, rb.root, rb.scrollView, rb.statusBarSpacer)
            rb.toolbar.setNavigationOnClickListener { finish() }
        }

        classicBinding?.let { cb ->
            val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)
            cb.favoritesSyncRoot.applySystemBarsInsets { insets ->
                val lp = cb.statusBarSpacer.layoutParams
                lp.height = insets.top
                cb.statusBarSpacer.layoutParams = lp
                cb.scrollView.setPadding(0, 0, 0, insets.bottom)
            }
            setSupportActionBar(cb.toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            cb.toolbar.setNavigationOnClickListener { finish() }
        }

        AccountSessionStore.onLibraryAccountChanged(accountChangeListener)
        views.btnSyncNow.setOnClickListener { syncNow() }
        views.btnGoLogin.setOnClickListener { LoginActivity.start(this) }
        views.btnImportUnassociated.setOnClickListener {
            lifecycleScope.launch {
                if (cn.partialy.pm.ui.dialog.UnassociatedLibraryImportPrompt.show(this@FavoritesSyncSettingsActivity, force = true)) {
                    withContext(Dispatchers.IO) {
                        loveManager.reload()
                        playlistCollectionManager.reload()
                    }
                    syncNow()
                }
            }
        }
    }

    override fun onDestroy() {
        AccountSessionStore.removeLibraryAccountChangedListener(accountChangeListener)
        growthRefresh?.cancel()
        band?.release()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        band?.refresh()
        if (intent.hasExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)) {
            val viewId = intent.getIntExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW, 0)
            intent.removeExtra(cn.partialy.pm.ui.settings.SettingsSearchIndex.EXTRA_VIEW)
            band?.locate(viewId)
        }
        refreshDisplay()
        refreshGrowth()
    }

    private fun refreshGrowth() {
        growthRefresh?.cancel()
        val session = AccountSessionStore.read(this)
        val generation = AccountSessionStore.libraryGeneration
        if (!session.loggedIn) return
        growthRefresh = lifecycleScope.launch {
            try {
                val user = configManager.getAccountMe(session.token)
                synchronized(AccountSessionStore.libraryBoundary) {
                    if (AccountSessionStore.libraryGeneration == generation && AccountSessionStore.read(this@FavoritesSyncSettingsActivity).user.id == session.user.id && user.id == session.user.id) {
                        AccountSessionStore.updateUser(this@FavoritesSyncSettingsActivity, user)
                        refreshDisplay()
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { /* Keep current-account data on a transient failure. */ }
        }
    }

    // ==================== 数据与状态展示 ====================

    private fun refreshDisplay() {
        val session = AccountSessionStore.read(this)
        val syncState = syncManager.state()
        val generation = AccountSessionStore.libraryGeneration
        val revision = ++displayRevision
        val accountId = if (session.loggedIn) session.user.id else null
        if (displayedAccountId != accountId || !session.loggedIn) {
            views.containerLoggedIn.visibility = View.GONE
            views.containerNotLoggedIn.visibility = if (session.loggedIn) View.GONE else View.VISIBLE
            views.contributorBadge.visibility = View.GONE
            views.avatarImageView.setImageResource(R.drawable.ic_pm_icon)
            displayedAccountId = accountId
        }
        views.growthCard.removeAllViews()
        views.growthCard.visibility = View.GONE
        if (session.loggedIn && session.user.contributorGrowth != null) {
            views.growthCard.addView(cn.partialy.pm.ui.credentialcontribution.buildFireflyGrowthCard(this, session.user, resolveAvatarUrl = configManager::resolveSystemUrl))
            views.growthCard.visibility = View.VISIBLE
        }

        lifecycleScope.launch {
            val (lovedCount, playlistCount, pendingOps) = withContext(Dispatchers.IO) {
                val loved = loveManager.getLoveList().size
                val playlists = playlistCollectionManager.getAllPlaylists().size
                val pending = if (session.loggedIn) {
                    SyncOutboxStore(this@FavoritesSyncSettingsActivity).listPending(session.user.id).size
                } else {
                    0
                }
                Triple(loved, playlists, pending)
            }

            if (revision != displayRevision || generation != AccountSessionStore.libraryGeneration || AccountSessionStore.read(this@FavoritesSyncSettingsActivity).user.id != session.user.id) return@launch
            if (session.loggedIn) {
                views.containerLoggedIn.visibility = View.VISIBLE
                views.containerNotLoggedIn.visibility = View.GONE
                views.accountNickname.text = session.user.displayName.ifBlank { "用户" }
                views.accountSubtitle.text = session.user.email.ifBlank {
                    session.user.phone.orEmpty()
                }.ifBlank { "UID: ${session.user.id}" }
                views.vipBadge.visibility = if (session.vipActive) View.VISIBLE else View.GONE
                cn.partialy.pm.ui.credentialcontribution.bindContributorBadge(views.contributorBadge, session.user, session.loggedIn)

                val avatarUrl = resolveAccountAvatarUrl(session.user)
                if (avatarUrl.isNullOrBlank()) {
                    views.avatarImageView.setImageResource(R.drawable.ic_pm_icon)
                } else {
                    views.avatarImageView.load(avatarUrl) {
                        placeholder(R.drawable.ic_pm_icon)
                        error(R.drawable.ic_pm_icon)
                        transformations(CircleCropTransformation())
                    }
                }
            } else {
                views.containerLoggedIn.visibility = View.GONE
                views.containerNotLoggedIn.visibility = View.VISIBLE
            }

            views.overviewLovedCount.text = getString(R.string.data_count_songs_format, lovedCount)
            views.overviewPlaylistCount.text = getString(R.string.data_count_playlists_format, playlistCount)
            views.overviewPendingOpsCount.text = "$pendingOps 条"
            if (refreshedBinding == null) {
                views.overviewPendingOpsCount.setTextColor(
                    ContextCompat.getColor(
                        this@FavoritesSyncSettingsActivity,
                        if (pendingOps > 0) R.color.orange_tag else R.color.primary,
                    ),
                )
            }
            views.overviewSyncVersion.text = if (session.loggedIn && syncState.lastVersion > 0L) {
                "v${syncState.lastVersion}"
            } else if (session.loggedIn) {
                "v0"
            } else {
                "-"
            }

            val showImport = session.loggedIn
            views.btnImportUnassociated.visibility = if (showImport) View.VISIBLE else View.GONE
            views.importDivider?.visibility = if (showImport) View.VISIBLE else View.GONE
            views.btnImportUnassociated.isEnabled = !isSyncing

            val canSync = session.loggedIn && !isSyncing
            views.btnSyncNow.isEnabled = canSync
            views.btnSyncNow.alpha = if (canSync) 1f else 0.45f
            views.btnSyncNow.text = if (isSyncing) {
                getString(R.string.settings_syncing)
            } else {
                getString(R.string.sync_now_button)
            }

            if (session.loggedIn && syncState.lastSyncAt > 0L) {
                val timeStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
                    .format(Date(syncState.lastSyncAt))
                views.lastSyncTimeText.text = timeStr
            } else {
                views.lastSyncTimeText.text = getString(R.string.settings_not_synced)
            }

            when {
                isSyncing -> {
                    views.syncStatusText.visibility = View.VISIBLE
                    views.syncStatusText.setText(R.string.sync_status_syncing)
                    views.syncStatusText.setTextColor(ContextCompat.getColor(this@FavoritesSyncSettingsActivity, R.color.search_brand))
                }
                syncState.lastError.isNotBlank() -> {
                    views.syncStatusText.visibility = View.VISIBLE
                    views.syncStatusText.text = getString(R.string.sync_status_failed, syncState.lastError)
                    views.syncStatusText.setTextColor(ContextCompat.getColor(this@FavoritesSyncSettingsActivity, R.color.red))
                }
                session.loggedIn && syncState.lastSyncAt > 0L -> {
                    views.syncStatusText.visibility = View.VISIBLE
                    views.syncStatusText.setText(R.string.sync_status_synced)
                    views.syncStatusText.setTextColor(ContextCompat.getColor(this@FavoritesSyncSettingsActivity, R.color.search_brand))
                }
                else -> {
                    views.syncStatusText.visibility = View.GONE
                }
            }
        }
    }

    private fun syncNow() {
        if (isSyncing) return
        isSyncing = true
        refreshDisplay()

        lifecycleScope.launch {
            val state = syncManager.syncNow()
            isSyncing = false
            refreshDisplay()
            val msg = if (state.lastError.isBlank()) {
                getString(R.string.settings_sync_complete)
            } else {
                state.lastError
            }
            if (state.lastError.isBlank()) PmMessage.success(this@FavoritesSyncSettingsActivity, msg)
            else PmMessage.error(this@FavoritesSyncSettingsActivity, msg)
        }
    }

    private fun resolveAccountAvatarUrl(user: AccountUser): String? {
        val raw = user.avatarUrl.ifBlank { user.avatar }.trim()
        if (raw.isBlank()) return null
        return configManager.resolveSystemUrl(raw)
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, FavoritesSyncSettingsActivity::class.java)
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }
}
