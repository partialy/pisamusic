package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMainBinding
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.localmain.LocalLibraryFragment
import cn.partialy.pm.ui.localmain.LocalMainBottomChromeController
import cn.partialy.pm.ui.localmain.LocalMainHost
import cn.partialy.pm.ui.localmain.LocalToolsFragment
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * 纯本地模式独立宿主 Activity：
 * - Tab 0：曲库（[LocalLibraryFragment]，「本地」+「已下载」）
 * - Tab 1：工具（[LocalToolsFragment]，离线状态 Hero + 离线功能 2×2 + 本地设置）
 * - 复用 [HomeMiniPlayerBinder] 直达 [PlayerActivity] 与 [cn.partialy.pm.ui.dialog.PlayerQueueBottomSheet]
 * - 重连过程不停止 MusicService，保持本地播放不断流
 */
@AndroidEntryPoint
class LocalMainActivity : BaseActivity(), LocalMainHost {

    override val defaultActivityTransitionEnabled: Boolean = false

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private lateinit var binding: ActivityLocalMainBinding
    private lateinit var bottomChromeController: LocalMainBottomChromeController
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null

    private var currentTab: Int = TAB_LIBRARY
    private var reconnectInProgress: Boolean = false
    private var lastBackPressMs: Long = 0L
    private var localModeReason: String? = null

    override val bottomContentInsetFlow: StateFlow<Int>
        get() = bottomChromeController.bottomContentInsetFlow

    override fun onCreate(savedInstanceState: Bundle?) {
        currentTab = savedInstanceState?.getInt(STATE_CURRENT_TAB, TAB_LIBRARY) ?: TAB_LIBRARY
        binding = ActivityLocalMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        // 确保进程重建后仍处于显式本地模式
        runtimeConfigManager.enterLocalMode()
        localModeReason = intent.getStringExtra(EXTRA_LOCAL_MODE_REASON)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)

        bottomChromeController = LocalMainBottomChromeController(binding).apply {
            attach()
        }

        mountFragmentsIfNeeded()
        selectTab(currentTab, animate = false)

        miniPlayerBinder = HomeMiniPlayerBinder(this, binding.homeMiniPlayer, musicController).apply {
            setupClicks()
            startObserving(this@LocalMainActivity)
        }

        bindNavClicks()
        binding.localMainRoot.applySystemBarsInsets { insets ->
            bottomChromeController.updateSystemNavBarInsetBottom(insets.bottom)
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (currentTab == TAB_LIBRARY && findLibraryFragment()?.handleBackPressed() == true) {
                        return
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastBackPressMs <= BACK_EXIT_WINDOW_MS) {
                        moveTaskToBack(true)
                    } else {
                        lastBackPressMs = now
                        PmMessage.info(this@LocalMainActivity, R.string.local_main_press_back_again)
                    }
                }
            },
        )

        loveManager.preloadFromDiskAsync()
        playlistCollectionManager.preloadIndexFromDiskAsync()
        musicController.ensurePlaybackService()

        showLocalModeNoticeIfNeeded()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        runtimeConfigManager.enterLocalMode()
        localModeReason = intent.getStringExtra(EXTRA_LOCAL_MODE_REASON)
        showLocalModeNoticeIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        bottomChromeController.syncFromPrefs()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_CURRENT_TAB, currentTab)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        bottomChromeController.release()
        super.onDestroy()
    }

    override fun requestReconnect() {
        if (reconnectInProgress || isFinishing || isDestroyed) return
        reconnectInProgress = true
        SplashActivity.startReconnect(this)
        finish()
    }

    override fun setBottomChromeVisible(visible: Boolean) {
        bottomChromeController.setBottomChromeVisible(visible)
    }

    override fun notifyLocalLibraryMutated() {
        findLibraryFragment()?.reloadLocalLibrary()
    }

    private fun mountFragmentsIfNeeded() {
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()
        var changed = false
        if (fm.findFragmentByTag(TAG_LIBRARY) == null) {
            tx.add(R.id.localLibraryContainer, LocalLibraryFragment(), TAG_LIBRARY)
            changed = true
        }
        if (fm.findFragmentByTag(TAG_TOOLS) == null) {
            tx.add(R.id.localToolsContainer, LocalToolsFragment(), TAG_TOOLS)
            changed = true
        }
        if (changed) tx.commitNow()
    }

    private fun bindNavClicks() = with(binding) {
        localIslandTabLibrary.setOnClickListener { selectTab(TAB_LIBRARY, animate = true) }
        localIslandTabTools.setOnClickListener { selectTab(TAB_TOOLS, animate = true) }
        localClassicTabLibrary.setOnClickListener { selectTab(TAB_LIBRARY, animate = true) }
        localClassicTabTools.setOnClickListener { selectTab(TAB_TOOLS, animate = true) }
    }

    private fun selectTab(tab: Int, animate: Boolean) = with(binding) {
        val next = tab.coerceIn(TAB_LIBRARY, TAB_TOOLS)
        currentTab = next
        val isLibrary = next == TAB_LIBRARY
        localLibraryContainer.visibility = if (isLibrary) View.VISIBLE else View.INVISIBLE
        localToolsContainer.visibility = if (isLibrary) View.INVISIBLE else View.VISIBLE
        if (!isLibrary) {
            findLibraryFragment()?.dismissPopups()
            findToolsFragment()?.refreshFromHost()
        }
        bottomChromeController.setSelectedTab(next, animate)
        bottomChromeController.notifyBackdropChanged()
    }

    private fun showLocalModeNoticeIfNeeded() {
        val reason = localModeReason?.takeIf { it.isNotBlank() } ?: return
        localModeReason = null
        binding.root.post {
            if (!isFinishing && !isDestroyed) {
                PmMessage.warning(this, getString(R.string.main_local_mode_entered))
            }
        }
    }

    private fun findLibraryFragment(): LocalLibraryFragment? =
        supportFragmentManager.findFragmentByTag(TAG_LIBRARY) as? LocalLibraryFragment

    private fun findToolsFragment(): LocalToolsFragment? =
        supportFragmentManager.findFragmentByTag(TAG_TOOLS) as? LocalToolsFragment

    companion object {
        const val TAB_LIBRARY = 0
        const val TAB_TOOLS = 1
        private const val TAG_LIBRARY = "local_library"
        private const val TAG_TOOLS = "local_tools"
        private const val STATE_CURRENT_TAB = "cn.partialy.pm.state.LOCAL_MAIN_TAB"
        private const val EXTRA_LOCAL_MODE_REASON = "cn.partialy.pm.extra.LOCAL_MODE_REASON"
        private const val BACK_EXIT_WINDOW_MS = 2_000L

        fun start(context: Context, localModeReason: String? = null) {
            val intent = Intent(context, LocalMainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                if (!localModeReason.isNullOrBlank()) {
                    putExtra(EXTRA_LOCAL_MODE_REASON, localModeReason)
                }
            }
            context.startActivity(intent)
        }
    }
}
