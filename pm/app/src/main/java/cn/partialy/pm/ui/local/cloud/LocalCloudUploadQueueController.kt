package cn.partialy.pm.ui.local.cloud

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.databinding.LayoutLocalCloudUploadQueueBinding
import cn.partialy.pm.network.personalcloud.PersonalCloudPlatform
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredPopupHandle

internal class LocalCloudUploadQueueController(
    private val activity: FragmentActivity,
    private val binding: LayoutLocalCloudUploadQueueBinding,
    private val uploadManager: PersonalCloudUploadManager,
    coverLoader: LocalCoverLoader,
    private val onBack: () -> Unit,
    private val onViewInCloud: (PersonalCloudPlatform) -> Unit,
) {
    private var activeTab = 0 // 0 = 上传中, 1 = 已完成
    private var searchQuery = ""
    private var allTasks: List<PersonalCloudUploadTask> = emptyList()
    private var tabMotion: PmAnimatedTextTabs? = null
    private var tabSignature: Pair<Int, Int>? = null
    private var popup: PmAnchoredPopupHandle? = null
    private var confirmDialog: android.app.Dialog? = null

    private val adapter = LocalCloudUploadTaskAdapter(coverLoader) { anchor, task ->
        handleTaskAction(anchor, task)
    }

    init {
        AnchoredPressHelper.attach(binding.uploadBackButton, pressedScale = 0.90f, pressedAlpha = 0.78f)
        AnchoredPressHelper.attach(binding.uploadClearButton, pressedScale = 0.90f, pressedAlpha = 0.78f) {
            if (binding.uploadClearButton.isEnabled) 1f else 0.38f
        }
        AnchoredPressHelper.attach(binding.uploadToggleAllButton, pressedScale = 0.94f, pressedAlpha = 0.78f)

        binding.uploadBackButton.setOnClickListener {
            hideKeyboard()
            onBack()
        }
        binding.uploadClearButton.setOnClickListener { confirmClearCurrentTab() }
        binding.uploadToggleAllButton.setOnClickListener { handleSubbarAction() }
        binding.uploadSearchClearButton.setOnClickListener { binding.uploadSearchInput.text?.clear() }
        binding.uploadSearchInput.doAfterTextChanged { editable ->
            val text = editable?.toString().orEmpty()
            searchQuery = text
            binding.uploadSearchClearButton.isVisible = text.isNotEmpty()
            render()
        }
        binding.uploadSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            hideKeyboard()
            true
        }

        binding.uploadRecyclerView.layoutManager = LinearLayoutManager(activity)
        binding.uploadRecyclerView.adapter = adapter
        binding.uploadRecyclerView.itemAnimator = null
        renderTabs(0, 0)
    }

    fun applyInsets(topPx: Int, bottomPx: Int) {
        binding.uploadStatusBarSpacer.updateLayoutParams { height = topPx }
        binding.uploadRecyclerView.updatePadding(bottom = dp(16) + bottomPx)
    }

    fun selectDefaultTabForOpen() {
        val activeCount = allTasks.count { !it.status.isTerminal }
        val doneCount = allTasks.count { it.status.isTerminal }
        selectTab(if (activeCount > 0 || doneCount == 0) 0 else 1)
    }

    fun selectTab(tabIndex: Int) {
        activeTab = if (tabIndex == 1) 1 else 0
        binding.uploadRecyclerView.scrollToPosition(0)
        render()
    }

    fun updateTasks(tasks: List<PersonalCloudUploadTask>) {
        allTasks = tasks
        render()
    }

    fun applyAppearanceFromPrefs() {
        binding.uploadRecyclerView.applyAppearanceFromPrefs()
    }

    fun hideKeyboard() {
        activity.getSystemService<InputMethodManager>()
            ?.hideSoftInputFromWindow(binding.uploadSearchInput.windowToken, 0)
        binding.uploadSearchInput.clearFocus()
    }

    fun dispose() {
        popup?.dismissImmediate()
        popup = null
        confirmDialog?.dismiss()
        confirmDialog = null
        tabMotion?.dispose()
        tabMotion = null
        binding.uploadRecyclerView.adapter = null
    }

    private fun render() = with(binding) {
        val activeList = allTasks.filter { !it.status.isTerminal }
        val doneList = allTasks.filter { it.status.isTerminal }
        renderTabs(activeList.size, doneList.size)

        val currentPool = if (activeTab == 0) activeList else doneList
        uploadClearButton.isEnabled = currentPool.isNotEmpty()
        uploadClearButton.alpha = if (currentPool.isNotEmpty()) 1f else 0.38f

        if (activeTab == 0 && activeList.isNotEmpty()) {
            val uploadingCnt = activeList.count { it.status == UploadTaskStatus.UPLOADING }
            val queuedCnt = activeList.count { it.status == UploadTaskStatus.QUEUED }
            val pausedCnt = activeList.count { it.status == UploadTaskStatus.PAUSED }
            val parts = buildList {
                if (uploadingCnt > 0) add(activity.getString(R.string.personal_cloud_upload_status_uploading, uploadingCnt))
                if (queuedCnt > 0) add(activity.getString(R.string.personal_cloud_upload_status_queued, queuedCnt))
                if (pausedCnt > 0) add(activity.getString(R.string.personal_cloud_upload_status_paused, pausedCnt))
            }
            uploadSubbarText.text = parts.joinToString(" · ")
            uploadToggleAllButton.setText(
                if (uploadingCnt > 0 || queuedCnt > 0) R.string.personal_cloud_upload_pause_all
                else R.string.personal_cloud_upload_resume_all,
            )
            uploadSubbar.isVisible = true
        } else if (activeTab == 1 && doneList.isNotEmpty()) {
            val okCnt = doneList.count { it.status == UploadTaskStatus.COMPLETED }
            val failCnt = doneList.count { it.status == UploadTaskStatus.FAILED }
            uploadSubbarText.text = if (failCnt > 0) {
                activity.getString(R.string.personal_cloud_upload_done_summary, doneList.size, okCnt, failCnt)
            } else {
                activity.getString(R.string.personal_cloud_upload_done_summary_ok, okCnt)
            }
            uploadToggleAllButton.setText(R.string.personal_cloud_upload_clear_records)
            uploadSubbar.isVisible = true
        } else {
            uploadSubbar.isVisible = false
        }

        val kw = searchQuery.trim()
        val visible = if (kw.isEmpty()) currentPool else currentPool.filter { t ->
            t.title.contains(kw, ignoreCase = true) ||
                t.artist.contains(kw, ignoreCase = true) ||
                t.platform.sourceKey.contains(kw, ignoreCase = true) ||
                t.platform.tagLabel.contains(kw, ignoreCase = true)
        }

        adapter.submitList(visible)
        val isEmpty = visible.isEmpty()
        uploadRecyclerView.isVisible = !isEmpty
        uploadEmptyContainer.isVisible = isEmpty
        if (isEmpty) {
            val emptyPool = currentPool.isEmpty()
            uploadEmptyIllustration.stateKind = if (emptyPool) PmStateKind.LIST_EMPTY else PmStateKind.SEARCH_EMPTY
            uploadEmptyTitle.setText(
                when {
                    !emptyPool -> R.string.local_music_no_matches
                    activeTab == 0 -> R.string.personal_cloud_upload_empty_active
                    else -> R.string.personal_cloud_upload_empty_done
                },
            )
            uploadEmptyHint.isVisible = emptyPool
        }
    }

    private fun renderTabs(activeCount: Int, doneCount: Int) {
        val sig = activeCount to doneCount
        if (tabSignature == sig) {
            tabMotion?.animateTo(activeTab)
            return
        }
        tabSignature = sig
        tabMotion?.dispose()
        binding.uploadTabs.removeAllViews()
        val labels = listOf(
            addTab(activity.getString(R.string.personal_cloud_upload_tab_active), activeCount) {
                if (activeTab != 0) {
                    activeTab = 0
                    binding.uploadRecyclerView.scrollToPosition(0)
                    render()
                }
            },
            addTab(activity.getString(R.string.personal_cloud_upload_tab_completed), doneCount) {
                if (activeTab != 1) {
                    activeTab = 1
                    binding.uploadRecyclerView.scrollToPosition(0)
                    render()
                }
            },
        )
        tabMotion = PmAnimatedTextTabs(
            binding.uploadTabs,
            labels.map { it.parent as View },
            labels,
            ContextCompat.getColor(activity, R.color.search_text_primary),
            ContextCompat.getColor(activity, R.color.search_text_secondary),
            16f / 18f,
            dp(18),
            dp(3),
            dp(3),
            GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xff38bdf8.toInt(), ContextCompat.getColor(activity, R.color.blue_selected)),
            ).apply { cornerRadius = dp(2).toFloat() },
            updateWeight = true,
        ).also { it.setProgress(activeTab.toFloat()) }
    }

    private fun addTab(title: String, count: Int, onClick: () -> Unit): TextView {
        val container = FrameLayout(activity).apply {
            minimumWidth = dp(64)
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
            AnchoredPressHelper.attach(this, pressedScale = 0.95f, pressedAlpha = 0.80f)
        }
        val label = TextView(activity).apply {
            gravity = Gravity.CENTER
            textSize = 18f
            setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(activity, R.color.search_text_primary))
            setPadding(dp(8), 0, dp(8), dp(4))
            val suffix = " $count"
            text = SpannableString(title + suffix).apply {
                setSpan(RelativeSizeSpan(0.72f), title.length, length, 0)
                setSpan(ForegroundColorSpan(ContextCompat.getColor(activity, R.color.search_text_secondary)), title.length, length, 0)
            }
        }
        label.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        label.minWidth = label.measuredWidth
        container.addView(label, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
        binding.uploadTabs.addView(container, LinearLayout.LayoutParams(-2, -1).apply { marginEnd = dp(8) })
        return label
    }

    private fun handleTaskAction(anchor: View, task: PersonalCloudUploadTask) {
        if (!task.status.isTerminal) {
            uploadManager.cancelTask(task.id)
            PmMessage.info(activity, "已取消上传「${task.title}」")
            return
        }
        val items = buildList {
            if (task.status == UploadTaskStatus.COMPLETED) {
                add(
                    PmAnchoredMenuItem(
                        title = activity.getString(R.string.personal_cloud_upload_view_in_cloud, task.platform.name),
                        iconRes = R.drawable.ic_cloud_upload_queue_24,
                    ) { onViewInCloud(task.platform) },
                )
            } else {
                add(
                    PmAnchoredMenuItem(
                        title = activity.getString(R.string.personal_cloud_upload_retry),
                        iconRes = R.drawable.ic_refresh_24,
                    ) {
                        uploadManager.retryTask(task.id)
                        activeTab = 0
                        render()
                    },
                )
            }
            add(
                PmAnchoredMenuItem(
                    title = activity.getString(R.string.personal_cloud_upload_remove_record),
                    iconRes = R.drawable.ic_delete_24,
                    danger = true,
                ) { uploadManager.removeTask(task.id) },
            )
        }
        popup = PmAnchoredMenu.show(anchor, items)
    }

    private fun handleSubbarAction() {
        if (activeTab == 1) {
            confirmClearCurrentTab()
            return
        }
        val activeList = allTasks.filter { !it.status.isTerminal }
        if (activeList.any { it.status == UploadTaskStatus.UPLOADING || it.status == UploadTaskStatus.QUEUED }) {
            uploadManager.pauseAll()
        } else {
            uploadManager.resumeAll()
        }
    }

    private fun confirmClearCurrentTab() {
        val pool = allTasks.filter { if (activeTab == 0) !it.status.isTerminal else it.status.isTerminal }
        if (pool.isEmpty()) return
        val isActive = activeTab == 0
        confirmDialog?.dismiss()
        confirmDialog = PmMinimalDialog.Builder(activity)
            .setTitle(activity.getString(if (isActive) R.string.personal_cloud_upload_clear_active_title else R.string.personal_cloud_upload_clear_done_title))
            .setMessage(activity.getString(if (isActive) R.string.personal_cloud_upload_clear_active_msg else R.string.personal_cloud_upload_clear_done_msg, pool.size))
            .setCancelButton(activity.getString(R.string.cancel))
            .setConfirmButton(
                activity.getString(R.string.dialog_ok),
                ContextCompat.getColor(activity, R.color.pm_dialog_danger),
            ) {
                if (isActive) uploadManager.clearActive() else uploadManager.clearCompleted()
            }
            .show()
    }

    private fun dp(value: Int): Int = (activity.resources.displayMetrics.density * value + 0.5f).toInt()
}
