package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.activity.setting.SettingAboutFragment
import cn.partialy.pm.activity.setting.SettingAnnouncementsFragment
import cn.partialy.pm.databinding.ActivitySettingsHostBinding
import cn.partialy.pm.nfc.ui.NfcCenterFragment
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.navigation.HyperOsSpringSlideTransitionSpec
import cn.partialy.pm.ui.navigation.MainSecondaryPageNavigator
import cn.partialy.pm.ui.settings.SettingsPageFragment
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class SettingsActivity : BaseActivity() {
    private lateinit var binding: ActivitySettingsHostBinding
    private lateinit var navigator: MainSecondaryPageNavigator
    private var pendingRoute: Intent? = null
    private var fragmentsStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsHostBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        val fm = supportFragmentManager
        if (fm.findFragmentById(R.id.settingsHomeContainer) == null) {
            fm.beginTransaction()
                .add(R.id.settingsHomeContainer, SettingsHomeFragment())
                .commitNow()
        }
        navigator = MainSecondaryPageNavigator(
            activity = this,
            fragmentManager = fm,
            overlayContainer = binding.settingsPageOverlay,
            drawerScrimView = binding.settingsPageScrim,
            drawerHostView = binding.settingsPageHost,
            container = binding.settingsPageContainer,
            isTabletDrawerMode = false,
            rootContentProvider = { binding.settingsHomeContainer },
            onChromeStateChanged = { _, _, _ -> },
            onStackStateChanged = ::syncPageLifecycle,
            onFrameChanged = {},
            onReturnedToRoot = {},
            onMiniPlayerSuppressedAnimated = {},
            onBeginMiniPlayerTransition = { 0f },
            hostedInMain = false,
        )
        navigator.restoreInstanceState(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!navigator.handleBackPressed()) finish()
            }
        })
        if (savedInstanceState == null) openRoute(intent)
    }

    override fun onStart() {
        super.onStart()
        // FragmentManager 此时才能创建子页视图，直达页直接参与首帧和 Activity 转场。
        fragmentsStarted = true
        dispatchPendingRoute(animate = false)
    }

    override fun onStop() {
        fragmentsStarted = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openRoute(intent)
    }

    override fun onPostResume() {
        super.onPostResume()
        dispatchPendingRoute()
    }

    private fun dispatchPendingRoute(animate: Boolean = true) {
        val route = pendingRoute ?: return
        pendingRoute = null
        openRoute(route, animate)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        navigator.saveInstanceState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        navigator.release()
        super.onDestroy()
    }

    internal fun closePage(page: Fragment) {
        if (page.id == R.id.settingsHomeContainer && !navigator.hasPages) finish()
        else navigator.close(page)
    }

    internal fun openRoute(request: Intent, animate: Boolean = true): Boolean {
        if (request.component?.className != SettingsActivity::class.java.name) return false
        if (!fragmentsStarted || supportFragmentManager.isStateSaved) {
            pendingRoute = Intent(request)
            return true
        }
        val destination = request.getStringExtra(EXTRA_PAGE)
        if (destination == null) {
            if (navigator.hasPages) navigator.clearAll()
            return true
        }
        val type = pages[destination] ?: return false
        val args = Bundle(request.extras ?: Bundle()).apply { remove(EXTRA_PAGE) }
        val current = navigator.topPage
        if (type == current?.javaClass && args.isEmpty) return true
        currentFocus?.let { PmImeActions.hide(it, clearFocus = true) }
        val page = supportFragmentManager.fragmentFactory.instantiate(classLoader, type.name)
        page.arguments = args
        return navigator.push(page, type.simpleName, HyperOsSpringSlideTransitionSpec, animate = animate)
    }

    private fun syncPageLifecycle(hasPages: Boolean) {
        val fm = supportFragmentManager
        if (fm.isStateSaved) return
        val front = if (hasPages) navigator.topPage else fm.findFragmentById(R.id.settingsHomeContainer)
        val transaction = fm.beginTransaction()
        fm.fragments.filterIsInstance<SettingsPageFragment>().forEach { page ->
            transaction.setMaxLifecycle(page, if (page === front) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
        }
        transaction.commitNow()
        binding.settingsHomeContainer.importantForAccessibility = if (hasPages) {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        }
    }

    companion object {
        private const val EXTRA_PAGE = "cn.partialy.pm.settings.PAGE"
        private val pages = listOf(
            PlaybackSettingsFragment::class.java,
            AppearanceSettingsFragment::class.java,
            PlayerSettingsFragment::class.java,
            DownloadSettingsFragment::class.java,
            AudioEffectsFragment::class.java,
            AudioEffectAdvancedFragment::class.java,
            AudioEffectModuleFragment::class.java,
            AudioEffectPresetEditFragment::class.java,
            PermissionSettingsFragment::class.java,
            LyricSettingsFragment::class.java,
            StatusBarLyricSettingsFragment::class.java,
            BluetoothLyricSettingsFragment::class.java,
            BluetoothLyricDevicesFragment::class.java,
            LockScreenSettingsFragment::class.java,
            LyricFontPickerFragment::class.java,
            LyricColorPresetsFragment::class.java,
            PlayerThemeFragment::class.java,
            DataManagementFragment::class.java,
            FavoritesSyncSettingsFragment::class.java,
            CacheManagementFragment::class.java,
            PlaybackCacheSongsFragment::class.java,
            DiagnosticsSettingsFragment::class.java,
            DevDebugFragment::class.java,
            LabsSettingsFragment::class.java,
            LogCenterFragment::class.java,
            FeedbackFragment::class.java,
            FeedbackHistoryFragment::class.java,
            SettingAnnouncementsFragment::class.java,
            SettingAboutFragment::class.java,
            ThirdPartyAccountsFragment::class.java,
            CustomSourceFragment::class.java,
            AudioAnalysisFragment::class.java,
            NfcCenterFragment::class.java,
        ).associateBy { it.name }

        internal fun pageIntent(context: Context, destination: Class<*>): Intent =
            if (destination.name in pages) {
                hostIntent(context).putExtra(EXTRA_PAGE, destination.name)
            } else {
                Intent(context, destination)
            }

        fun start(context: Context, @Suppress("UNUSED_PARAMETER") preferDrawer: Boolean = true) {
            AppActivityTransitions.startDrawerPage(context, hostIntent(context))
        }

        private fun hostIntent(context: Context): Intent =
            Intent(context, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    }
}
