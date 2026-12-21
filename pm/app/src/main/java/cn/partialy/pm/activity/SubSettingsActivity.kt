package cn.partialy.pm.activity

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import androidx.core.view.doOnNextLayout
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.settings.SettingsSearchIndex
import cn.partialy.pm.ui.settings.SettingsSectionGrouping
import cn.partialy.pm.ui.settings.SettingsTargetPulse
import cn.partialy.pm.ui.settings.SubSettingsAdapter
import cn.partialy.pm.ui.settings.SubSettingsItem
import cn.partialy.pm.ui.settings.SubSettingsSection
import com.google.android.material.appbar.MaterialToolbar

abstract class SubSettingsActivity : BaseActivity() {
    private lateinit var binding: Views

    private class Views(val root: ViewGroup) {
        val toolbar: MaterialToolbar = checkNotNull(root.findViewById(R.id.toolbar))
        val settingsList: RecyclerView = checkNotNull(root.findViewById(R.id.settingsList))
    }

    private lateinit var settingsAdapter: SubSettingsAdapter
    private var headerPreviewAdapter: RefreshedHeaderAdapter? = null

    private var header: SettingsHeaderController? = null
    private var pendingItem: String? = null
    private val pulse = SettingsTargetPulse()

    protected abstract val settingsPageTitle: CharSequence
    protected open val openAsDrawer = true

    protected abstract fun createSettingsSections(): List<SubSettingsSection>

    /** 焕新模式可选顶部预览/状态插槽（通过 ConcatAdapter 挂载于列表首位，零套娃且随列表自然滚动）。 */
    protected open fun createRefreshedHeaderView(parent: ViewGroup): View? = null

    protected open fun bindRefreshedHeaderView(view: View) = Unit

    protected open fun onRefreshedHeaderDetached(view: View) = Unit

    protected open fun onConfigureToolbar(toolbar: MaterialToolbar) = Unit

    protected open fun onSettingsItemClick(item: SubSettingsItem) = Unit

    protected open fun onSettingsSwitchChanged(item: SubSettingsItem.Switch, checked: Boolean) = Unit

    protected open fun onSettingsStepperChanged(item: SubSettingsItem.Stepper, value: Int) = Unit

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = Views(layoutInflater.inflate(R.layout.activity_sub_settings_refreshed, null) as ViewGroup)
        pendingItem = if (savedInstanceState == null) intent.getStringExtra(SettingsSearchIndex.EXTRA_ITEM) else null
        if (openAsDrawer) setDrawerContentView(binding.root, savedInstanceState) else setContentView(binding.root)
        super.onCreate(savedInstanceState)

        binding.toolbar.title = settingsPageTitle
        binding.toolbar.setNavigationOnClickListener { finish() }
        onConfigureToolbar(binding.toolbar)

        settingsAdapter = SubSettingsAdapter(
            onItemClick = ::onSettingsItemClick,
            onSwitchChanged = ::onSettingsSwitchChanged,
            onStepperChanged = { item, value ->
                onSettingsStepperChanged(item, value)
                refreshHeaderPreview()
                header?.refresh()
            },
        )

        // XML inflate(parent, false) 仍需通过 RecyclerView 的 LayoutManager 生成 LayoutParams。
        binding.settingsList.layoutManager = LinearLayoutManager(this)

        val preview = createRefreshedHeaderView(binding.settingsList)
        val rootAdapter: RecyclerView.Adapter<*> = if (preview != null) {
            RefreshedHeaderAdapter(
                headerView = preview,
                onBind = ::bindRefreshedHeaderView,
                onDetach = ::onRefreshedHeaderDetached,
            ).also { headerPreviewAdapter = it }.let { headerAdp ->
                ConcatAdapter(headerAdp, settingsAdapter)
            }
        } else {
            settingsAdapter
        }

        binding.settingsList.apply {
            adapter = rootAdapter
            itemAnimator = null
        }
        header = SettingsHeaderController(this, binding.root, binding.settingsList, protectIme = true)
        refreshSettings()
    }

    override fun onResume() {
        super.onResume()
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
        headerPreviewAdapter?.release()
        header?.release()
        if (::settingsAdapter.isInitialized) {
            settingsAdapter.stopAllSteppers()
        }
        super.onDestroy()
    }

    protected fun refreshHeaderPreview() {
        headerPreviewAdapter?.rebind()
    }

    protected fun refreshSettings() {
        headerPreviewAdapter?.rebind()
        val sections = createSettingsSections()
        val shown = SettingsSectionGrouping.group(this, sections)
        val headerOffset = if (headerPreviewAdapter != null) 1 else 0
        settingsAdapter.submitList(shown) {
            val target = pendingItem ?: return@submitList
            val index = shown.indexOfFirst { section -> section.items.any { it.id == target } }
            if (index < 0) {
                pendingItem = null
                return@submitList
            }
            val adapterPosition = index + headerOffset
            val manager = binding.settingsList.layoutManager as LinearLayoutManager
            manager.scrollToPositionWithOffset(adapterPosition, 0)
            binding.settingsList.doOnNextLayout {
                if (pendingItem != target) return@doOnNextLayout
                val row = manager.findViewByPosition(adapterPosition)?.findViewWithTag<View>(target) ?: return@doOnNextLayout
                val location = IntArray(2)
                val listLocation = IntArray(2)
                row.getLocationOnScreen(location)
                binding.settingsList.getLocationOnScreen(listLocation)
                val delta = location[1] - listLocation[1] - binding.settingsList.paddingTop
                if (delta > 0) binding.settingsList.scrollBy(0, delta)
                pendingItem = null
                pulse.show(row, blink = intent.getBooleanExtra(SettingsSearchIndex.EXTRA_ITEM_BLINK, false))
            }
        }
        header?.refresh()
    }

    private class RefreshedHeaderAdapter(
        private val headerView: View,
        private val onBind: (View) -> Unit,
        private val onDetach: (View) -> Unit,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        init {
            setHasStableIds(true)
        }

        override fun getItemCount(): Int = 1

        override fun getItemId(position: Int): Long = HEADER_STABLE_ID

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            object : RecyclerView.ViewHolder(headerView) {}

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            onBind(headerView)
        }

        fun rebind() {
            onBind(headerView)
        }

        fun release() {
            onDetach(headerView)
        }

        private companion object {
            const val HEADER_STABLE_ID = -991731L
        }
    }
}
