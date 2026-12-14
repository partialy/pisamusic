package cn.partialy.pm.ui.customsource

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemCustomSourceHeaderBinding
import cn.partialy.pm.ui.widget.PmStateKind

internal class CustomSourceHeaderAdapter(
    private val onToggleMaster: (Boolean) -> Unit,
    private val onPickMode: () -> Unit,
    private val onPickDownloadMode: () -> Unit,
    private val onImportClick: () -> Unit,
    private val onRetryClick: () -> Unit,
) : RecyclerView.Adapter<CustomSourceHeaderAdapter.Holder>() {

    private var state: CustomSourceUiState = CustomSourceUiState()

    init {
        setHasStableIds(true)
    }

    fun submitState(next: CustomSourceUiState) {
        state = next
        notifyItemChanged(0, PAYLOAD_BIND)
    }

    override fun getItemCount(): Int = 1

    override fun getItemId(position: Int): Long = HEADER_ID

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemCustomSourceHeaderBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        holder.bind(state)
    }

    override fun onBindViewHolder(holder: Holder, position: Int, payloads: MutableList<Any>) {
        holder.bind(state)
    }

    inner class Holder(
        private val binding: ItemCustomSourceHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        init {
            binding.masterEnableRow.setOnClickListener {
                if (binding.masterEnableSwitch.isEnabled) {
                    onToggleMaster(!binding.masterEnableSwitch.isChecked)
                }
            }
            binding.playbackModeRow.setOnClickListener {
                if (!state.savingConfig && !state.loading) onPickMode()
            }
            binding.downloadModeRow.setOnClickListener {
                if(!state.savingConfig&&!state.loading)onPickDownloadMode()
            }
            binding.importSourceButton.setOnClickListener {
                if (!state.previewLoading && !state.confirming) onImportClick()
            }
        }

        fun bind(ui: CustomSourceUiState) {
            val ctx = binding.root.context
            val busyConfig = ui.savingConfig || ui.loading

            binding.playbackPendingBadge.isVisible = !ui.capabilities.playbackRoutingReady

            binding.masterEnableSwitch.setOnCheckedChangeListener(null)
            binding.masterEnableSwitch.isChecked = ui.registry.enabled
            binding.masterEnableSwitch.isEnabled = !busyConfig
            binding.masterEnableRow.alpha = if (busyConfig) 0.65f else 1f
            binding.masterEnableSwitch.setOnCheckedChangeListener { _, checked ->
                if (checked != ui.registry.enabled) onToggleMaster(checked)
            }

            binding.playbackModeValue.text = CustomSourceDisplayMapper.modeLabel(ui.registry.playbackMode)
            binding.playbackModeSummary.text = if (ui.capabilities.playbackRoutingReady) {
                CustomSourceDisplayMapper.providerModes
                    .firstOrNull { it.mode == ui.registry.playbackMode }
                    ?.summary
                    .orEmpty()
            } else {
                ctx.getString(R.string.custom_source_playback_mode_pending)
            }
            binding.playbackModeRow.alpha = if (busyConfig) 0.65f else 1f
            binding.downloadModeValue.text=CustomSourceDisplayMapper.modeLabel(ui.registry.downloadMode)
            binding.downloadModeRow.alpha=if(busyConfig)0.65f else 1f

            val count = ui.scripts.size
            binding.manageSectionTitle.text = if (count > 0) {
                ctx.getString(R.string.custom_source_section_manage_count, count)
            } else {
                ctx.getString(R.string.custom_source_section_manage)
            }
            binding.manageDragHint.isVisible = count > 1

            val importEnabled = !ui.previewLoading && !ui.confirming
            binding.importSourceButton.isEnabled = importEnabled
            binding.importSourceButton.alpha = if (importEnabled) 1f else 0.55f

            val showLoading = ui.loading && count == 0
            val showError = !showLoading && ui.loadError != null && count == 0
            val showEmpty = !showLoading && !showError && count == 0

            binding.loadingContainer.isVisible = showLoading
            if (showLoading) binding.loadingAnimation.start()

            binding.stateContainer.isVisible = showError || showEmpty
            if (showError) {
                binding.stateMessageView.stateKind = PmStateKind.ERROR
                binding.stateMessageView.text = ui.loadError
                binding.stateActionButton.isVisible = true
                binding.stateActionButton.setText(R.string.custom_source_retry)
                binding.stateActionButton.setOnClickListener { onRetryClick() }
            } else if (showEmpty) {
                binding.stateMessageView.stateKind = PmStateKind.LIST_EMPTY
                binding.stateMessageView.setText(R.string.custom_source_empty)
                binding.stateActionButton.isVisible = true
                binding.stateActionButton.setText(R.string.custom_source_import_btn)
                binding.stateActionButton.setOnClickListener { onImportClick() }
            }
        }
    }

    private companion object {
        const val HEADER_ID = -731901L
        const val PAYLOAD_BIND = "bind"
    }
}
