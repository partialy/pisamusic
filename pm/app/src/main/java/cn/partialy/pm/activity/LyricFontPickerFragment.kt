package cn.partialy.pm.activity

import cn.partialy.pm.ui.settings.SettingsPageFragment
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityLyricFontPickerBinding
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.font.ActiveLyricTypeface
import cn.partialy.pm.ui.player.font.InstalledLyricFontRecord
import cn.partialy.pm.ui.player.font.LyricFontCatalogState
import cn.partialy.pm.ui.player.font.LyricFontManager
import cn.partialy.pm.ui.player.font.LyricFontSource
import cn.partialy.pm.ui.player.font.RemoteLyricFontDto
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 全局歌词字体选择与管理页（支持大屏右侧抽屉）：
 * - 支持系统默认、本地导入 .ttf/.otf 与服务端 R2 在线字体库按需下载
 * - 所选字体全局应用于所有歌词（主播放器、封面精简歌词、状态栏歌词）
 */
class LyricFontPickerFragment : SettingsPageFragment() {

    private lateinit var binding: ActivityLyricFontPickerBinding
    private lateinit var fontManager: LyricFontManager
    private val adapter = FontListAdapter()

    private val importFontLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val result = fontManager.importLocalFont(uri)
            result.onSuccess { record ->
                PmMessage.success(settingsHost, getString(R.string.lyric_font_import_success, record.name))
            }.onFailure { err ->
                PmMessage.error(settingsHost, err.message ?: "导入字体失败")
            }
        }
    }

    override fun createPage(savedInstanceState: Bundle?) {
        binding = ActivityLyricFontPickerBinding.inflate(layoutInflater)
        setPageContentView(binding.root)
        super.createPage(savedInstanceState)

        fontManager = LyricFontManager.getInstance(settingsHost)
        settingsHost.enableEdgeToEdgeSystemBars()
        binding.root.applySystemBarsInsets { insets ->
            binding.root.setPadding(insets.left, insets.top, insets.right, insets.bottom)
        }

        val density = resources.displayMetrics.density
        binding.fontPickerPreviewCard.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.parseColor("#243044"), Color.parseColor("#111827")),
        ).apply {
            cornerRadius = 16f * density
        }

        binding.fontPickerBackButton.setOnClickListener { closePage() }
        binding.fontPickerRefreshButton.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch { fontManager.refreshCatalog() }
        }
        binding.fontPickerImportButton.setOnClickListener {
            importFontLauncher.launch(
                arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-opentype", "*/*"),
            )
        }

        binding.fontPickerRecycler.layoutManager = LinearLayoutManager(settingsHost)
        binding.fontPickerRecycler.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    fontManager.activeTypeface.collect { active ->
                        bindPreviewCard(active)
                    }
                }
                launch {
                    fontManager.catalogState.collect { state ->
                        bindCatalogState(state)
                    }
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            fontManager.refreshCatalog()
        }
    }

    private fun bindPreviewCard(active: ActiveLyricTypeface) {
        binding.fontPickerPreviewTag.text = "当前应用：${active.displayName}"
        active.applyToTextView(binding.fontPickerPreviewMain, wantBold = true)
        active.applyToTextView(binding.fontPickerPreviewSub, wantBold = false)
    }

    private fun bindCatalogState(state: LyricFontCatalogState) {
        binding.fontPickerRefreshButton.alpha = if (state.isRefreshing) 0.45f else 1f
        if (!state.errorMessage.isNullOrBlank()) {
            binding.fontPickerStatusBanner.visibility = View.VISIBLE
            binding.fontPickerStatusBanner.text = state.errorMessage
        } else {
            binding.fontPickerStatusBanner.visibility = View.GONE
        }

        val rows = buildList {
            add(FontRowItem.Header(getString(R.string.lyric_font_section_local)))
            add(
                FontRowItem.SystemEntry(
                    isActive = state.activeFontId.isEmpty(),
                ),
            )
            val localRecords = state.installedRecords.values
                .filter { it.source == LyricFontSource.LOCAL_IMPORT }
                .sortedByDescending { it.installedAt }
            localRecords.forEach { rec ->
                add(
                    FontRowItem.LocalEntry(
                        record = rec,
                        isActive = state.activeFontId == rec.id,
                    ),
                )
            }

            if (state.remoteItems.isNotEmpty() || state.isRefreshing) {
                add(FontRowItem.Header(getString(R.string.lyric_font_section_online)))
            }
            state.remoteItems.forEach { remote ->
                val installed = state.installedRecords[remote.id]
                add(
                    FontRowItem.RemoteEntry(
                        remote = remote,
                        installed = installed,
                        isActive = state.activeFontId == remote.id,
                        progress = state.downloadProgress[remote.id],
                    ),
                )
            }
        }
        adapter.submit(rows)
    }

    private fun confirmDelete(fontId: String, name: String) {
        PmMinimalDialog.show(
            context = settingsHost,
            title = getString(R.string.lyric_font_delete_confirm_title),
            message = getString(R.string.lyric_font_delete_confirm_message, name),
            confirmText = getString(R.string.lyric_font_delete),
            cancelText = getString(R.string.cancel),
            onConfirm = { fontManager.deleteFont(fontId) },
        )
    }

    private sealed class FontRowItem {
        data class Header(val title: String) : FontRowItem()
        data class SystemEntry(val isActive: Boolean) : FontRowItem()
        data class LocalEntry(val record: InstalledLyricFontRecord, val isActive: Boolean) : FontRowItem()
        data class RemoteEntry(
            val remote: RemoteLyricFontDto,
            val installed: InstalledLyricFontRecord?,
            val isActive: Boolean,
            val progress: Int?,
        ) : FontRowItem()
    }

    private inner class FontListAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var items: List<FontRowItem> = emptyList()

        fun submit(list: List<FontRowItem>) {
            items = list
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is FontRowItem.Header -> 0
            else -> 1
        }

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return if (viewType == 0) {
                val tv = TextView(parent.context).apply {
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(parent.context, R.color.listen_together_field_label))
                    val dp = resources.displayMetrics.density
                    setPadding(0, (12 * dp).toInt(), 0, (6 * dp).toInt())
                }
                object : RecyclerView.ViewHolder(tv) {}
            } else {
                val v = LayoutInflater.from(parent.context).inflate(R.layout.item_lyric_font, parent, false)
                FontEntryHolder(v)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is FontRowItem.Header -> (holder.itemView as TextView).text = item.title
                is FontRowItem.SystemEntry -> (holder as FontEntryHolder).bindSystem(item)
                is FontRowItem.LocalEntry -> (holder as FontEntryHolder).bindLocal(item)
                is FontRowItem.RemoteEntry -> (holder as FontEntryHolder).bindRemote(item)
            }
        }
    }

    private inner class FontEntryHolder(root: View) : RecyclerView.ViewHolder(root) {
        private val nameTv: TextView = root.findViewById(R.id.fontItemName)
        private val badgeTv: TextView = root.findViewById(R.id.fontItemBadge)
        private val metaTv: TextView = root.findViewById(R.id.fontItemMeta)
        private val previewTv: TextView = root.findViewById(R.id.fontItemPreview)
        private val deleteBtn: TextView = root.findViewById(R.id.fontItemDeleteBtn)
        private val actionBtn: TextView = root.findViewById(R.id.fontItemActionBtn)

        fun bindSystem(item: FontRowItem.SystemEntry) {
            nameTv.text = getString(R.string.lyric_font_system_default)
            badgeTv.visibility = View.GONE
            metaTv.text = getString(R.string.lyric_font_system_default_desc)
            previewTv.visibility = View.GONE
            deleteBtn.visibility = View.GONE
            applyActionButton(active = item.isActive, label = if (item.isActive) getString(R.string.lyric_font_in_use) else getString(R.string.lyric_font_apply)) {
                if (!item.isActive) fontManager.selectFont("")
            }
        }

        fun bindLocal(item: FontRowItem.LocalEntry) {
            val rec = item.record
            nameTv.text = rec.name
            badgeTv.visibility = View.VISIBLE
            badgeTv.text = "本地"
            badgeTv.background = pillBg(ColorUtils.setAlphaComponent(primaryColor(), 30), 6f)
            metaTv.text = "本地导入 · ${formatBytes(rec.regularSizeBytes)}"
            previewTv.visibility = View.GONE
            deleteBtn.visibility = View.VISIBLE
            deleteBtn.setOnClickListener { confirmDelete(rec.id, rec.name) }
            applyActionButton(active = item.isActive, label = if (item.isActive) getString(R.string.lyric_font_in_use) else getString(R.string.lyric_font_apply)) {
                if (!item.isActive) fontManager.selectFont(rec.id)
            }
        }

        fun bindRemote(item: FontRowItem.RemoteEntry) {
            val remote = item.remote
            nameTv.text = remote.name
            if (remote.license.isNotBlank()) {
                badgeTv.visibility = View.VISIBLE
                badgeTv.text = remote.license
                badgeTv.background = pillBg(ColorUtils.setAlphaComponent(primaryColor(), 30), 6f)
            } else {
                badgeTv.visibility = View.GONE
            }
            val totalBytes = remote.regular.sizeBytes + (remote.bold?.sizeBytes ?: 0L)
            val authorPart = remote.author.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
            val boldPart = if (remote.bold != null) " · 含粗体" else ""
            metaTv.text = "$authorPart${remote.regular.format.uppercase(Locale.US)} · ${formatBytes(totalBytes)}$boldPart"

            if (remote.previewText.isNotBlank()) {
                previewTv.visibility = View.VISIBLE
                previewTv.text = remote.previewText
            } else {
                previewTv.visibility = View.GONE
            }

            if (item.installed != null) {
                deleteBtn.visibility = View.VISIBLE
                deleteBtn.setOnClickListener { confirmDelete(remote.id, remote.name) }
                applyActionButton(
                    active = item.isActive,
                    label = if (item.isActive) getString(R.string.lyric_font_in_use) else getString(R.string.lyric_font_apply),
                ) {
                    if (!item.isActive) fontManager.selectFont(remote.id)
                }
            } else {
                deleteBtn.visibility = View.GONE
                val progress = item.progress
                if (progress != null) {
                    applyActionButton(active = false, label = getString(R.string.lyric_font_downloading, progress), enabled = false) {}
                } else {
                    applyActionButton(active = false, label = getString(R.string.lyric_font_download)) {
                        viewLifecycleOwner.lifecycleScope.launch {
                            fontManager.downloadFont(remote).onSuccess { rec ->
                                PmMessage.success(settingsHost, getString(R.string.lyric_font_download_success, rec.name))
                            }.onFailure { err ->
                                PmMessage.error(settingsHost, err.message ?: "下载字体失败")
                            }
                        }
                    }
                }
            }
        }

        private fun applyActionButton(
            active: Boolean,
            label: String,
            enabled: Boolean = true,
            onClick: () -> Unit,
        ) {
            actionBtn.text = label
            actionBtn.isEnabled = enabled && !active
            val primary = primaryColor()
            if (active) {
                actionBtn.setTextColor(primary)
                actionBtn.background = pillBg(ColorUtils.setAlphaComponent(primary, 32), 999f)
                actionBtn.setOnClickListener(null)
            } else {
                actionBtn.setTextColor(Color.WHITE)
                actionBtn.background = pillBg(if (enabled) primary else ColorUtils.setAlphaComponent(primary, 120), 999f)
                actionBtn.setOnClickListener(if (enabled) ({ onClick() }) else null)
            }
        }

        private fun primaryColor(): Int = ContextCompat.getColor(settingsHost, R.color.blue_selected)

        private fun pillBg(color: Int, radiusDp: Float): GradientDrawable = GradientDrawable().apply {
            cornerRadius = radiusDp * resources.displayMetrics.density
            setColor(color)
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 KB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb)
        else String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    companion object {
        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                SettingsActivity.pageIntent(context, LyricFontPickerFragment::class.java),
            )
        }
    }
}
