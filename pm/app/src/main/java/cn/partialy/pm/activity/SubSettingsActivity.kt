package cn.partialy.pm.activity

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.ui.settings.SettingsSearchIndex
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.settings.SettingsSectionGrouping
import cn.partialy.pm.ui.settings.SettingsTargetPulse
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.activity.base.BaseActivity
import com.google.android.material.appbar.MaterialToolbar
import cn.partialy.pm.ui.settings.SubSettingsAdapter
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection

abstract class SubSettingsActivity : BaseActivity() {
    private lateinit var binding: Views

    private class Views(val root: ViewGroup) {
        val toolbar: MaterialToolbar = checkNotNull(root.findViewById(R.id.toolbar))
        val settingsList: RecyclerView = checkNotNull(root.findViewById(R.id.settingsList))
    }
    private lateinit var settingsAdapter: SubSettingsAdapter

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private var header: SettingsHeaderController? = null
    private var pendingItem: String? = null
    private val pulse = SettingsTargetPulse()

    protected abstract val settingsPageTitle: CharSequence

    protected abstract fun createSettingsSections(): List<SubSettingsSection>

    protected open fun onSettingsItemClick(item: SubSettingsItem) = Unit

    protected open fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) = Unit

    protected open fun onSettingsStepperChanged(item: SubSettingsItem.Stepper, value: Int) = Unit

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        val layout = if (layoutMode == SettingsPrefs.LayoutMode.Refreshed)
            R.layout.activity_sub_settings_refreshed else R.layout.activity_sub_settings
        binding = Views(layoutInflater.inflate(layout, null) as ViewGroup)
        pendingItem = if (savedInstanceState == null) intent.getStringExtra(SettingsSearchIndex.EXTRA_ITEM) else null
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        if (layoutMode == SettingsPrefs.LayoutMode.Classic) {
            setSupportActionBar(binding.toolbar)
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
            supportActionBar?.setDisplayShowTitleEnabled(true)
        }
        binding.toolbar.title = settingsPageTitle
        binding.toolbar.setNavigationOnClickListener { finish() }

        settingsAdapter = SubSettingsAdapter(
            refreshed = layoutMode == SettingsPrefs.LayoutMode.Refreshed,
            onItemClick = ::onSettingsItemClick,
            onSwitchChanged = ::onSettingsSwitchChanged,
            onStepperChanged = { item, value ->
                onSettingsStepperChanged(item, value)
                header?.refresh()
            },
        )
        binding.settingsList.apply {
            layoutManager = LinearLayoutManager(this@SubSettingsActivity)
            adapter = settingsAdapter
            itemAnimator = null
        }
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            header = SettingsHeaderController(this, binding.root, binding.settingsList, protectIme = true)
        }
        refreshSettings()
    }

    override fun onResume() {
        super.onResume()
        if (::layoutMode.isInitialized && layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        header?.refresh()
        if (::settingsAdapter.isInitialized) refreshSettings()
    }

    override fun onPause() {
        if (::settingsAdapter.isInitialized) {
            settingsAdapter.commitAllSteppers()
            settingsAdapter.stopAllSteppers()
        }
        super.onPause()
    }

    override fun onDestroy() {
        pulse.cancel()
        header?.release()
        if (::settingsAdapter.isInitialized) {
            settingsAdapter.stopAllSteppers()
        }
        super.onDestroy()
    }

    protected fun refreshSettings() {
        if (layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        val sections = createSettingsSections()
        val shown = if (layoutMode == SettingsPrefs.LayoutMode.Refreshed)
            SettingsSectionGrouping.group(this, sections) else sections
        settingsAdapter.submitList(shown) {
            val target = pendingItem ?: return@submitList
            val index = shown.indexOfFirst { section -> section.items.any { it.id == target } }
            if (index < 0) {
                pendingItem = null
                return@submitList
            }
            val manager = binding.settingsList.layoutManager as LinearLayoutManager
            manager.scrollToPositionWithOffset(index, 0)
            binding.settingsList.doOnNextLayout {
                if (pendingItem != target) return@doOnNextLayout
                val row = manager.findViewByPosition(index)?.findViewWithTag<View>(target) ?: return@doOnNextLayout
                val location = IntArray(2)
                val listLocation = IntArray(2)
                row.getLocationOnScreen(location)
                binding.settingsList.getLocationOnScreen(listLocation)
                val delta = location[1] - listLocation[1] - binding.settingsList.paddingTop
                if (delta > 0) binding.settingsList.scrollBy(0, delta)
                pendingItem = null
                pulse.show(row)
            }
        }
        header?.refresh()
    }
}
