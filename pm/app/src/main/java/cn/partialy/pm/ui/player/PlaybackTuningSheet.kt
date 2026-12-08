package cn.partialy.pm.ui.player

import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.widget.SeekBar
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.BottomSheetPlaybackTuningBinding
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.tuning.TuningBlockReason
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch

internal object PlaybackTuningSheet {
    fun show(activity: ComponentActivity, music: MusicController, onDismiss: () -> Unit): BottomSheetDialog {
        val binding = BottomSheetPlaybackTuningBinding.inflate(activity.layoutInflater)
        val dialog = PmBottomSheet.createDialog(activity)
        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        var rendering = false
        var pitchTracking = false
        var pitchCancelled = false

        fun pitchLabel(value: Int) {
            binding.pitchNormal.text = if (value == 0) activity.getString(R.string.playback_tuning_normal)
            else activity.getString(R.string.playback_tuning_pitch_value, value)
            binding.pitchSlider.contentDescription = activity.getString(R.string.playback_tuning_pitch) +
                " " + binding.pitchNormal.text
        }

        fun render() {
            val state = music.playbackTuningState.value
            val config = state.config
            val room = state.roomActive
            val adjustable = !room && config.enabled
            rendering = true
            binding.tuningEnabled.isChecked = config.enabled && !room
            binding.tuningEnabled.isEnabled = !room
            binding.speedScale.isEnabled = adjustable
            binding.pitchSlider.isEnabled = adjustable
            binding.pitchNormal.isEnabled = adjustable
            if (!adjustable) {
                binding.speedScale.cancelPreview()
                pitchCancelled = pitchTracking
                pitchTracking = false
                binding.pitchSlider.parent?.requestDisallowInterceptTouchEvent(false)
            }
            binding.speedScale.setStep(if (room) 10 else config.speedStep)
            if (!pitchTracking) {
                binding.pitchSlider.progress = if (room) 5 else config.pitchSemitones + 5
                pitchLabel(binding.pitchSlider.progress - 5)
            }
            binding.pitchSlider.alpha = if (adjustable) 1f else .45f
            binding.pitchNormal.alpha = if (adjustable) 1f else .45f
            val notice = when {
                room -> R.string.playback_tuning_room_blocked
                !config.enabled -> null
                state.reason == TuningBlockReason.PLAYER_UNAVAILABLE -> R.string.playback_tuning_unavailable
                state.reason == TuningBlockReason.UNSUPPORTED -> R.string.playback_tuning_unsupported
                state.reason == TuningBlockReason.APPLY_FAILED -> R.string.playback_tuning_failed
                else -> null
            }
            binding.tuningNotice.isVisible = notice != null
            notice?.let { binding.tuningNotice.setText(it) }
            rendering = false
        }

        fun submit(action: () -> Unit) {
            action()
            render()
            when (music.playbackTuningState.value.reason) {
                TuningBlockReason.APPLY_FAILED -> PmMessage.info(activity, R.string.playback_tuning_failed)
                TuningBlockReason.UNSUPPORTED -> PmMessage.info(activity, R.string.playback_tuning_unsupported)
                else -> Unit
            }
        }

        binding.tuningEnabled.setOnCheckedChangeListener { _, checked ->
            if (!rendering) submit { music.setPlaybackTuningEnabled(checked) }
        }
        binding.speedScale.onCommit = { step -> submit { music.setPlaybackSpeedStep(step) } }
        binding.pitchSlider.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> pitchCancelled = false
                MotionEvent.ACTION_CANCEL -> pitchCancelled = true
            }
            false
        }
        binding.pitchSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(seekBar: SeekBar) {
                pitchTracking = true
                pitchCancelled = false
                seekBar.parent?.requestDisallowInterceptTouchEvent(true)
            }

            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || rendering || pitchCancelled || !seekBar.isEnabled) return
                seekBar.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                pitchLabel(progress - 5)
                if (!pitchTracking) submit { music.setPlaybackPitchSemitones(progress - 5) }
            }

            override fun onStopTrackingTouch(seekBar: SeekBar) {
                val commit = pitchTracking && !pitchCancelled && seekBar.isEnabled
                pitchTracking = false
                pitchCancelled = false
                seekBar.parent?.requestDisallowInterceptTouchEvent(false)
                if (commit) submit { music.setPlaybackPitchSemitones(seekBar.progress - 5) } else render()
            }
        })
        binding.pitchNormal.setOnClickListener {
            if (music.playbackTuningState.value.config.pitchSemitones != 0) {
                binding.pitchNormal.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                submit { music.setPlaybackPitchSemitones(0) }
            }
        }
        render()
        dialog.show()
        PmBottomSheet.configureExpanded(dialog, maxHeightFraction = .9f)
        PmMessage.register(dialog)
        val job = activity.lifecycleScope.launch { music.playbackTuningState.collect { render() } }
        dialog.setOnDismissListener {
            job.cancel()
            binding.speedScale.cancelPreview()
            pitchTracking = false
            onDismiss()
        }
        return dialog
    }
}
