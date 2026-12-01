package cn.partialy.pm.activity

import android.app.Activity
import android.app.Dialog
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.activity.viewModels
import androidx.activity.addCallback
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalLyricMatchBinding
import cn.partialy.pm.download.storage.DownloadReadAccess
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.lyricmatch.*
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@AndroidEntryPoint
class LocalLyricMatchActivity : BaseActivity() {
    private val vm: LocalLyricMatchViewModel by viewModels()
    private lateinit var binding: ActivityLocalLyricMatchBinding
    private var confirmation: Dialog? = null
    private var selected: Pair<MatchGroup, MatchCandidate>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLocalLyricMatchBinding.inflate(layoutInflater)
        setContentView(binding.root)
        enableEdgeToEdgeSystemBars()
        binding.root.applySystemBarsInsets(protectIme = true) { bars ->
            binding.root.updatePadding(top = bars.top, left = bars.left, right = bars.right)
            binding.results.updatePadding(bottom = bars.bottom + (8 * resources.displayMetrics.density).toInt())
        }
        val target = vm.target ?: run { finish(); return }
        binding.targetText.text = getString(R.string.lyric_match_target, target.name, target.artist)
        val adapter = LocalLyricMatchAdapter(vm::retry, vm::retry, ::confirm)
        binding.results.layoutManager = GridLayoutManager(this, 3).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int) = adapter.span(position)
            }
        }
        binding.results.adapter = adapter
        binding.searchInput.setText(vm.keyword)
        binding.backButton.setOnClickListener { if (!vm.state.value.saving) finish() }
        onBackPressedDispatcher.addCallback(this) { if (!vm.state.value.saving) finish() }
        binding.clearSearch.setOnClickListener { binding.searchInput.text?.clear(); binding.searchInput.requestFocus() }
        binding.searchButton.setOnClickListener { submitSearch() }
        binding.searchInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) { submitSearch(); true } else false
        }
        lifecycleScope.launch {
            val default = vm.keyword.ifBlank {
                withContext(Dispatchers.IO) { DownloadReadAccess.displayName(this@LocalLyricMatchActivity, target.id)?.substringBeforeLast('.') }.orEmpty()
            }
            if (binding.searchInput.text.isNullOrBlank()) binding.searchInput.setText(default)
            vm.start(default)
        }
        lifecycleScope.launch {
            vm.state.collect { screen ->
                if (screen.invalid) {
                    confirmation?.dismiss()
                    if (!isFinishing) finish()
                    return@collect
                }
                if (screen.saved) {
                    confirmation?.dismiss()
                    setResult(Activity.RESULT_OK)
                    finish()
                    return@collect
                }
                selected?.let { (group, item) -> if (!vm.canUse(group, item)) confirmation?.dismiss() }
                adapter.submit(screen)
                binding.emptyText.isVisible = screen.groups.isEmpty()
                binding.emptyText.setText(if (runtimeConfigManager.isLocalMode()) R.string.lyric_match_offline else R.string.lyric_match_no_sources)
                binding.searchButton.isEnabled = !screen.saving
                binding.searchButton.setText(if (screen.saving) R.string.lyric_match_saving else R.string.lyric_match_search)
                binding.searchInput.isEnabled = !screen.saving
                binding.clearSearch.isEnabled = !screen.saving
                if (screen.saveFailed) {
                    PmMessage.error(this@LocalLyricMatchActivity, R.string.lyric_match_save_failed)
                    vm.consumeFailure()
                }
            }
        }
    }
    private fun submitSearch() {
        val text = binding.searchInput.text.toString().trim()
        if (text.isBlank()) { binding.searchInput.error = getString(R.string.lyric_match_keyword); return }
        confirmation?.dismiss()
        vm.query(text)
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        binding.searchInput.clearFocus()
        binding.results.scrollToPosition(0)
    }
    private fun confirm(group: MatchGroup, item: MatchCandidate) {
        val target = vm.target ?: return
        if (!vm.canUse(group, item)) return
        confirmation?.dismiss()
        val duration = target.durationMs
        val remote = item.row.durationSec?.toLong()?.times(1000L)
        val mismatch = duration != null && remote != null && duration > 0 && remote > 0 &&
            abs(duration - remote) > maxOf(8000L, duration / 20L)
        val message = buildString {
            append(getString(R.string.lyric_match_confirm_message, item.row.title, target.name))
            append("\n").append(item.row.artist).append(" · ").append(group.source.songType.name)
            append(" · ").append(item.preview?.format?.name.orEmpty())
            if (mismatch) append("\n\n").append(getString(R.string.lyric_match_version_warning))
        }
        selected = group to item
        confirmation = PmMinimalDialog.show(this, title = getString(R.string.lyric_match_confirm_title),
            message = message, cancelText = getString(R.string.lyric_match_cancel),
            confirmText = getString(R.string.lyric_match_confirm), onConfirm = { vm.save(group, item) })
        confirmation?.setOnDismissListener { selected = null; confirmation = null }
    }

    override fun onDestroy() {
        confirmation?.dismiss()
        super.onDestroy()
    }
}
