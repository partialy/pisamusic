package cn.partialy.pm.activity

import cn.partialy.pm.ui.message.PmMessage

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.animation.LinearInterpolator
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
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
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.mine.MinePlaylistCoverResolver
import cn.partialy.pm.ui.playlistdetail.PlaylistCoverRequestBinder
import cn.partialy.pm.ui.playlistedit.PlaylistEditError
import cn.partialy.pm.ui.playlistedit.PlaylistEditViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class PlaylistEditActivity : BaseActivity() {
    private val viewModel: PlaylistEditViewModel by viewModels()
    private lateinit var binding: ActivityPlaylistEditBinding
    private lateinit var coverBinder: PlaylistCoverRequestBinder
    private var coverValue: String? = null
    private var savingMessage: cn.partialy.pm.ui.message.MessageHandle? = null
    private var rendering = false
    private var discardDialog: android.app.Dialog? = null
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(viewModel::selectImage)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPlaylistEditBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)
        coverBinder = PlaylistCoverRequestBinder(binding.coverView, MinePlaylistCoverResolver.defaultLocalCoverRes())
        enableEdgeToEdgeSystemBars()
        binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.MAX_WITH_NAV,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { bars ->
                binding.root.updatePadding(left = bars.left, right = bars.right, top = bars.top)
            },
        )
        binding.backButton.setOnClickListener { requestLeave() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = requestLeave()
        })
        binding.nameInput.doAfterTextChanged { if (!rendering) viewModel.setName(it.toString()) }
        binding.descriptionInput.doAfterTextChanged { if (!rendering) viewModel.setDescription(it.toString()) }
        binding.coverButton.setOnClickListener { showCoverActions() }
        binding.saveButton.setOnClickListener {
            if (!viewModel.state.value.hasChanges) {
                viewModel.discard()
                finish()
            } else viewModel.save()
        }
        viewModel.initialize(intent.getStringExtra(EXTRA_ID).orEmpty())
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    rendering = true
                    if (binding.nameInput.text.toString() != state.name) binding.nameInput.setText(state.name)
                    if (binding.descriptionInput.text.toString() != state.description) binding.descriptionInput.setText(state.description)
                    rendering = false
                    if (coverValue != state.cover) {
                        coverValue = state.cover
                        coverBinder.bind(SongType.LOCAL, state.cover)
                    }
                    val enabled = !state.loading && !state.busy && !state.saving && !completionScheduled
                    binding.nameLayout.isEnabled = enabled
                    binding.descriptionLayout.isEnabled = enabled
                    binding.coverButton.isEnabled = enabled
                    binding.saveButton.isEnabled = enabled
                    binding.backButton.isEnabled = enabled || completionScheduled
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
                            PlaylistEditError.DESCRIPTION_TOO_LONG -> PmMessage.warning(this@PlaylistEditActivity, message)
                            else -> PmMessage.error(this@PlaylistEditActivity, message)
                        }
                        viewModel.consumeError()
                        if (error == PlaylistEditError.NOT_FOUND) finish()
                    }
                    if (state.saved && !completionScheduled) {
                        completionScheduled = true
                        binding.saveButton.isEnabled = false
                        cn.partialy.pm.ui.message.PmMessageFlow.showSuccessThenFinish(this@PlaylistEditActivity, getString(R.string.playlist_edit_saved))
                    }
                }
            }
        }
    }

    private var completionScheduled = false

    private fun requestLeave() {
        if (completionScheduled) { finish(); return }
        val state = viewModel.state.value
        if (state.busy || state.saving || state.loading) return
        if (!state.hasChanges) {
            viewModel.discard()
            finish()
        } else if (discardDialog?.isShowing != true) {
            discardDialog = PmMinimalDialog.Builder(this)
                .setMessage(getString(R.string.playlist_edit_discard))
                .setCancelButton(getString(R.string.cancel))
                .setConfirmButton(getString(R.string.playlist_edit_discard_confirm)) {
                    viewModel.discard()
                    finish()
                }.show()
        }
    }

    private fun showCoverActions() {
        val actions=mutableListOf(
            ActionMenuItem(R.drawable.ic_image_24, getString(R.string.playlist_edit_gallery)) { imagePicker.launch("image/*") },
            ActionMenuItem(R.drawable.ic_delete_24, getString(R.string.playlist_edit_default)) { viewModel.selectCover("") },
        )
        if(viewModel.state.value.uploadStatus.isNotBlank()) actions.add(
            ActionMenuItem(R.drawable.ic_image_24,getString(R.string.playlist_cover_retry)) { viewModel.retryCoverUpload() })
        ActionMenuBottomSheet.show(this, actions, bindHeader = { root ->
            root.findViewById<TextView>(R.id.songInfoTitleView).text = getString(R.string.playlist_edit_cover)
            root.findViewById<TextView>(R.id.songInfoArtistView).text = viewModel.state.value.uploadStatus.ifBlank { viewModel.state.value.name }
            root.findViewById<android.widget.ImageView>(R.id.songInfoCoverView).setImageDrawable(binding.coverView.drawable)
        })
    }

    private fun renderSaving(saving: Boolean) {
        if (saving) {
            binding.saveButton.setText(R.string.playlist_edit_saving)
            if (savingMessage == null) savingMessage = cn.partialy.pm.ui.message.PmMessage.loading(this)
        } else {
            savingMessage?.dismiss()
            savingMessage = null
            binding.saveButton.setText(R.string.playlist_edit_save)
        }
    }

    override fun onDestroy() {
        savingMessage?.dismiss()
        discardDialog?.dismiss()
        coverBinder.dispose()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "playlist_edit_id"
        fun start(context: Context, playlistId: String) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, PlaylistEditActivity::class.java).putExtra(EXTRA_ID, playlistId),
            )
        }
    }
}
