package cn.partialy.pm.ui.playlistedit

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityPlaylistEditBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.message.PmMessageFlow
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.playlistdetail.PlaylistCoverRequestBinder
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@AndroidEntryPoint
internal class PlaylistEditFragment : Fragment(), PmSecondaryPageFragment {
    private val viewModel: PlaylistEditViewModel by viewModels()
    private var pageBinding: ActivityPlaylistEditBinding? = null
    private val binding get() = checkNotNull(pageBinding)
    private var imeBinding: PmImeBindingHandle? = null
    private var saveCompletion: Job? = null
    private var isSecondaryForeground = false
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    override val suppressSecondaryMiniPlayerOnEntry: Boolean get() = true

    private lateinit var coverBinder: PlaylistCoverRequestBinder
    private var coverValue: String? = null
    private var savingMessage: cn.partialy.pm.ui.message.MessageHandle? = null
    private var rendering = false
    private var discardDialog: android.app.Dialog? = null
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(viewModel::selectImage)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        pageBinding = ActivityPlaylistEditBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        coverBinder = PlaylistCoverRequestBinder(binding.coverView, MinePlaylistCoverResolver.defaultLocalCoverRes())
        if (secondaryHost == null) requireActivity().enableEdgeToEdgeSystemBars()
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { bars ->
                binding.root.updatePadding(left = bars.left, right = bars.right, top = bars.top)
            },
        )
        binding.backButton.setOnClickListener { requestLeave() }
        binding.nameInput.doAfterTextChanged { if (!rendering) viewModel.setName(it.toString()) }
        binding.descriptionInput.doAfterTextChanged { if (!rendering) viewModel.setDescription(it.toString()) }
        binding.coverButton.setOnClickListener { showCoverActions() }
        binding.saveButton.setOnClickListener {
            if (!viewModel.state.value.hasChanges) {
                viewModel.discard()
                closePage()
            } else viewModel.save()
        }
        viewModel.initialize(arguments?.getString(EXTRA_ID).orEmpty())
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    rendering = true
                    if (binding.nameInput.text.toString() != state.name) binding.nameInput.setText(state.name)
                    if (binding.descriptionInput.text.toString() != state.description) binding.descriptionInput.setText(state.description)
                    rendering = false
                    if (coverValue != state.cover) {
                        coverValue = state.cover
                        coverBinder.bind(SongType.LOCAL, state.cover)
                    }
                    val enabled = !state.loading && !state.busy && !state.saving && !state.saved
                    binding.nameLayout.isEnabled = enabled
                    binding.descriptionLayout.isEnabled = enabled
                    binding.coverButton.isEnabled = enabled
                    binding.saveButton.isEnabled = enabled
                    binding.backButton.isEnabled = enabled || state.saved
                    renderSaving(state.saving)
                    state.error?.let { error ->
                        val message = when (error) {
                            PlaylistEditError.NOT_FOUND -> R.string.playlist_edit_not_found
                            PlaylistEditError.NAME_REQUIRED, PlaylistEditError.NAME_TOO_LONG -> R.string.playlist_edit_name_invalid
                            PlaylistEditError.DESCRIPTION_TOO_LONG -> R.string.playlist_edit_description_invalid
                            PlaylistEditError.IMAGE_FAILED -> R.string.playlist_edit_image_failed
                            PlaylistEditError.SAVE_FAILED -> R.string.playlist_edit_save_failed
                        }
                        when (error) {
                            PlaylistEditError.NAME_REQUIRED, PlaylistEditError.NAME_TOO_LONG,
                            PlaylistEditError.DESCRIPTION_TOO_LONG -> PmMessage.warning(this@PlaylistEditFragment, message)
                            else -> PmMessage.error(this@PlaylistEditFragment, message)
                        }
                        viewModel.consumeError()
                        if (error == PlaylistEditError.NOT_FOUND) closePage()
                    }
                    if (state.saved && saveCompletion?.isActive != true) {
                        saveCompletion = PmMessageFlow.showSuccessThenNavigate(
                            this@PlaylistEditFragment,
                            R.string.playlist_edit_saved,
                        ) { closePage() }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isSecondaryForeground) applyWindowAppearance()
    }

    override fun onSecondaryBackPressed(): Boolean {
        val field = focusedField()
        if (field != null && imeBinding?.currentState?.imeVisible == true) {
            PmImeActions.hide(field, clearFocus = true)
        } else {
            requestLeave()
        }
        return true
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (isForeground) {
            applyWindowAppearance()
        } else {
            focusedField()?.let { PmImeActions.hide(it, clearFocus = true) }
        }
    }

    private fun focusedField(): View? {
        val page = pageBinding ?: return null
        return page.nameInput.takeIf { it.hasFocus() } ?: page.descriptionInput.takeIf { it.hasFocus() }
    }

    private fun applyWindowAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val page = pageBinding ?: return
        val host = activity as? BaseActivity ?: return
        if (host.isEmbeddedPlayerOpen()) return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(host.window, page.root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        focusedField()?.let { PmImeActions.hide(it, clearFocus = true) }
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun requestLeave() {
        val leave = {
            if (!viewModel.state.value.saved) viewModel.discard()
            closePage()
        }
        if (!interceptSecondaryStackDismiss(leave)) leave()
    }

    override fun interceptSecondaryStackDismiss(onApproved: () -> Unit): Boolean {
        if (pageBinding == null) return true
        val state = viewModel.state.value
        if (state.saved) return false
        if (state.busy || state.saving || state.loading) return true
        if (!state.hasChanges) return false
        if (discardDialog?.isShowing != true) {
            discardDialog = PmMinimalDialog.Builder(requireActivity())
                .setMessage(getString(R.string.playlist_edit_discard))
                .setCancelButton(getString(R.string.cancel))
                .setConfirmButton(getString(R.string.playlist_edit_discard_confirm), action = onApproved)
                .show()
        }
        return true
    }

    private fun showCoverActions() {
        val actions = mutableListOf(
            ActionMenuItem(R.drawable.ic_image_24, getString(R.string.playlist_edit_gallery)) { imagePicker.launch("image/*") },
            ActionMenuItem(R.drawable.ic_delete_24, getString(R.string.playlist_edit_default)) { viewModel.selectCover("") },
        )
        if (viewModel.state.value.uploadStatus.isNotBlank()) {
            actions.add(ActionMenuItem(R.drawable.ic_image_24, getString(R.string.playlist_cover_retry)) {
                viewModel.retryCoverUpload()
            })
        }
        ActionMenuBottomSheet.show(requireActivity(), actions, bindHeader = { root ->
            root.findViewById<TextView>(R.id.songInfoTitleView).text = getString(R.string.playlist_edit_cover)
            root.findViewById<TextView>(R.id.songInfoArtistView).text = viewModel.state.value.uploadStatus.ifBlank { viewModel.state.value.name }
            root.findViewById<android.widget.ImageView>(R.id.songInfoCoverView).setImageDrawable(binding.coverView.drawable)
        })
    }

    private fun renderSaving(saving: Boolean) {
        if (saving) {
            binding.saveButton.setText(R.string.playlist_edit_saving)
            if (savingMessage == null) savingMessage = PmMessage.loading(requireActivity())
        } else {
            savingMessage?.dismiss()
            savingMessage = null
            binding.saveButton.setText(R.string.playlist_edit_save)
        }
    }

    override fun onDestroyView() {
        saveCompletion?.cancel()
        saveCompletion = null
        imeBinding?.dispose()
        imeBinding = null
        savingMessage?.dismiss()
        savingMessage = null
        discardDialog?.dismiss()
        discardDialog = null
        coverBinder.dispose()
        coverValue = null
        pageBinding = null
        super.onDestroyView()
    }

    companion object {
        private const val EXTRA_ID = "playlist_edit_id"
        const val ROUTE_TAG = "playlist_edit"

        fun newArguments(playlistId: String): Bundle = Bundle().apply {
            putString(EXTRA_ID, playlistId)
        }
    }
}
