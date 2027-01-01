package cn.partialy.pm.activity.setting

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.os.Bundle
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.announcement.AnnouncementDetailBottomSheet
import cn.partialy.pm.databinding.ActivitySettingAnnouncementsNativeBinding
import cn.partialy.pm.model.AnnouncementItem
import cn.partialy.pm.network.repository.SystemRepository
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.settings.AnnouncementsNativeAdapter
import cn.partialy.pm.ui.settings.SettingsHeaderController
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.pmPageFailureKind
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 系统公告（纯原生重构，移除 WebView）：
 * - 接入淡蓝白氛围顶底与线性磨砂羽化顶栏；
 * - 最新一条公告以顶部单层晴空蓝焦点卡呈现，其余按方案 A 无框直铺列表排列；
 * - 点击任意公告直接唤起原生 [AnnouncementDetailBottomSheet]，支持「全部已读」。
 */
@AndroidEntryPoint
class SettingAnnouncementsFragment : SettingsPageFragment() {

    @Inject
    lateinit var systemRepository: SystemRepository

    private lateinit var binding: ActivitySettingAnnouncementsNativeBinding
    private lateinit var adapter: AnnouncementsNativeAdapter
    private var header: SettingsHeaderController? = null
    private var announcements: List<AnnouncementItem> = emptyList()
    private val readIds = linkedSetOf<String>()

    override fun createPage(savedInstanceState: Bundle?) {
        binding = ActivitySettingAnnouncementsNativeBinding.inflate(layoutInflater)
        setPageContentView(binding.root)
        super.createPage(savedInstanceState)

        header = SettingsHeaderController(settingsHost, binding.root, binding.announcementsRecyclerView)
        binding.toolbar.setTitle(R.string.settings_announcements)
        binding.toolbar.setNavigationOnClickListener { closePage() }

        readIds.addAll(systemRepository.confirmedAnnouncementIds())

        adapter = AnnouncementsNativeAdapter(::openAnnouncementDetail)
        binding.announcementsRecyclerView.apply {
            layoutManager = LinearLayoutManager(settingsHost)
            adapter = this@SettingAnnouncementsFragment.adapter
            itemAnimator = null
        }

        binding.btnMarkAllRead.setOnClickListener { markAllRead() }
        loadPageData()
    }

    override fun onResume() {
        super.onResume()
        header?.refresh()
    }

    override fun onDestroyView() {
        header?.release()
        super.onDestroyView()
    }

    private fun loadPageData() {
        showLoadingState()
        viewLifecycleOwner.lifecycleScope.launch {
            val response = systemRepository.getAnnouncements().getOrElse {
                if (it is CancellationException) throw it
                showErrorState(getString(R.string.page_announcement_load_failed), it)
                return@launch
            }
            if (!response.success || response.code != 0) {
                showErrorState(
                    response.msg.ifBlank { getString(R.string.page_announcement_load_failed) },
                    null,
                )
                return@launch
            }
            announcements = response.data
            if (announcements.isEmpty()) {
                showEmptyState()
                return@launch
            }
            showContentState()
            renderList()
        }
    }

    private fun renderList() {
        adapter.submit(announcements, readIds)
        val hasUnread = announcements.any { it.id !in readIds }
        binding.btnMarkAllRead.isVisible = announcements.isNotEmpty() && hasUnread
    }

    private fun openAnnouncementDetail(item: AnnouncementItem) {
        if (readIds.add(item.id)) {
            renderList()
        }
        AnnouncementDetailBottomSheet.show(
            activity = settingsHost,
            item = item,
            onConfirmed = {
                systemRepository.confirmAnnouncement(item, rememberLocally = true)
                if (readIds.add(item.id)) {
                    renderList()
                }
            },
        )
    }

    private fun markAllRead() {
        val unread = announcements.filter { it.id !in readIds }
        if (unread.isEmpty()) return
        unread.forEach { item ->
            readIds.add(item.id)
            systemRepository.confirmAnnouncement(item, rememberLocally = true)
        }
        renderList()
        PmMessage.success(settingsHost, R.string.settings_announcements_marked_all)
    }

    private fun showLoadingState() {
        binding.announcementsLoadingContainer.isVisible = true
        binding.announcementsRecyclerView.isVisible = false
        binding.announcementsEmptyView.isVisible = false
        binding.announcementsErrorView.isVisible = false
        binding.btnMarkAllRead.isVisible = false
    }

    private fun showContentState() {
        binding.announcementsLoadingContainer.isVisible = false
        binding.announcementsEmptyView.isVisible = false
        binding.announcementsErrorView.isVisible = false
        binding.announcementsRecyclerView.isVisible = true
    }

    private fun showEmptyState() {
        binding.announcementsLoadingContainer.isVisible = false
        binding.announcementsRecyclerView.isVisible = false
        binding.announcementsErrorView.isVisible = false
        binding.btnMarkAllRead.isVisible = false
        binding.announcementsEmptyView.stateKind = PmStateKind.LIST_EMPTY
        binding.announcementsEmptyView.setText(R.string.announcement_empty)
        binding.announcementsEmptyView.isVisible = true
    }

    private fun showErrorState(message: String, error: Throwable?) {
        binding.announcementsLoadingContainer.isVisible = false
        binding.announcementsRecyclerView.isVisible = false
        binding.announcementsEmptyView.isVisible = false
        binding.btnMarkAllRead.isVisible = false
        binding.announcementsErrorView.setActions(onRetry = {
            binding.announcementsErrorView.setRetrying()
            loadPageData()
        })
        binding.announcementsErrorView.showFailure(pmPageFailureKind(settingsHost, error), message)
    }
}
