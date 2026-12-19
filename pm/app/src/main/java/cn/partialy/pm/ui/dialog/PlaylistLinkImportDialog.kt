package cn.partialy.pm.ui.dialog

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.WyPlaylistDetailActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.DialogPlaylistLinkImportBinding
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.network.repository.KgRepository
import cn.partialy.pm.utils.playlistUtil.PlaylistShareLinkParser
import cn.partialy.pm.utils.playlistUtil.PlaylistShareLinkResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** 只解析并打开在线歌单，不写入收藏或本地歌单。 */
object PlaylistLinkImportDialog {
    fun show(
        activity: BaseActivity,
        repository: WyCookieRepository,
        kgRepository: KgRepository,
        musicServiceRepository: cn.partialy.pm.network.musicservice.MusicServiceRepository,
        onDismiss: (() -> Unit)? = null,
    ) {
        val binding = DialogPlaylistLinkImportBinding.inflate(LayoutInflater.from(activity))
        var request: Job? = null
        var busy = false
        var closed = false
        var loadingMessage: cn.partialy.pm.ui.message.MessageHandle? = null
        fun message(resId: Int) {
            binding.linkInputLayout.error = activity.getString(resId)
        }
        binding.linkInput.doAfterTextChanged { binding.linkInputLayout.error = null }
        fun setBusy(dialog: Dialog, value: Boolean) {
            busy = value
            binding.linkInputLayout.isEnabled = !value
            loadingMessage?.dismiss()
            loadingMessage = null
            dialog.findViewById<TextView>(R.id.confirmButton)?.apply {
                isEnabled = !value
                alpha = if (value) 0.65f else 1f
                if (value) {
                    setText(R.string.playlist_link_loading)
                    loadingMessage = cn.partialy.pm.ui.message.PmMessage.loading(activity, dialog = dialog)
                } else {
                    setText(R.string.playlist_link_open)
                }
            }
        }
        binding.linkInputLayout.setEndIconOnClickListener {
            if (busy) return@setEndIconOnClickListener
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            // 只读取用户主动点击时的最新一项文本，不把 URI 强制转换成文本。
            val text = runCatching {
                clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
            }.getOrNull()
            if (text.isNullOrBlank()) {
                message(R.string.playlist_link_clipboard_empty)
            } else {
                binding.linkInput.setText(text)
                binding.linkInput.setSelection(binding.linkInput.text?.length ?: 0)
            }
        }
        val dialog = PmSlotDialog.Builder(activity)
            .setHeaderLayout(R.layout.dialog_pm_title_header) { view, _ ->
                view.findViewById<TextView>(R.id.dialogTitleText).apply {
                    setText(R.string.playlist_link_input_title)
                    gravity = Gravity.CENTER
                }
            }
            .setContentView(binding.root)
            .setCancelButton(activity.getString(R.string.cancel))
            .setConfirmButton(activity.getString(R.string.playlist_link_open), dismissOnConfirm = false) { dialog ->
                if (busy) return@setConfirmButton
                val parsed = PlaylistShareLinkParser.parse(binding.linkInput.text.toString())
                val online = if (parsed == PlaylistShareLinkResult.Invalid) cn.partialy.pm.utils.playlistUtil.MusicServicePlaylistLinkParser.parse(binding.linkInput.text.toString()) else null
                if (parsed == PlaylistShareLinkResult.Invalid && (online == null || !cn.partialy.pm.network.config.MusicSourceRuntime.can(online.source.songType, cn.partialy.pm.network.config.MusicCapability.PLAYLIST_PARSE))) {
                    message(R.string.playlist_link_invalid)
                    return@setConfirmButton
                }
                binding.linkInputLayout.error = null
                val failureMessage = if (parsed is PlaylistShareLinkResult.Netease ||
                    online?.source == cn.partialy.pm.network.musicservice.MusicServiceSource.QQ
                ) R.string.playlist_account_load_failed else R.string.playlist_link_failed
                setBusy(dialog, true)
                val libraryGeneration = cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration
                request = activity.lifecycleScope.launch {
                    try {
                        // 请求只准备导航动作；确认弹窗仍存活后才执行，防止取消后的迟到跳转。
                        val openPlaylist: () -> Unit = withTimeout(30_000) {
                            when (parsed) {
                                is PlaylistShareLinkResult.Netease -> {
                                    val metadata = repository.getPlaylistMetadata(parsed.playlistId).getOrThrow()
                                    val open: () -> Unit = {
                                        WyPlaylistDetailActivity.start(activity, parsed.playlistId, metadata.name.orEmpty(),
                                            metadata.coverImgUrl.orEmpty(), "", metadata.trackCount?.coerceAtLeast(0) ?: 0,
                                            CollectedPlaylistType.WY)
                                    }
                                    open
                                }
                                is PlaylistShareLinkResult.Kugou -> {
                                    val metadata = kgRepository.getPlaylistMetadata(parsed.playlistId).getOrThrow()
                                    val open: () -> Unit = {
                                        PlaylistDetailActivity.start(activity, parsed.playlistId, metadata.name,
                                            metadata.pic, metadata.intro.ifBlank { metadata.tags }, metadata.count.coerceAtLeast(0))
                                    }
                                    open
                                }
                                PlaylistShareLinkResult.Invalid -> {
                                    val target = online ?: error("Invalid playlist link")
                                    val qqSessionKey = if (target.source == cn.partialy.pm.network.musicservice.MusicServiceSource.QQ) {
                                        musicServiceRepository.qqPlaylistSessionKey()
                                    } else null
                                    val (meta, tracks) = musicServiceRepository.parsePlaylist(target.source, target.link)
                                    check(qqSessionKey == null || qqSessionKey == musicServiceRepository.qqPlaylistSessionKey())
                                    val id = requireNotNull(meta.id)
                                    val songs = tracks.map { it.toSongInfo() }
                                    val open: () -> Unit = {
                                        cn.partialy.pm.activity.MusicServicePlaylistDetailActivity.start(activity, target.source.platform, id,
                                            meta.name.orEmpty(), meta.cover.orEmpty(), meta.description.orEmpty(), songs.size,
                                            snapshotToken = cn.partialy.pm.ui.playlistdetail.OnlinePlaylistBatchSessionStore.put(songs, target.source.songType, id),
                                            qqSessionKey = qqSessionKey)
                                    }
                                    open
                                }
                            }
                        }
                        if (closed || activity.isFinishing || activity.isDestroyed || libraryGeneration != cn.partialy.pm.network.auth.AccountSessionStore.libraryGeneration) return@launch
                        openPlaylist()
                        dialog.dismiss()
                    } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
                        if (!closed) message(failureMessage)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        if (!closed) message(failureMessage)
                    } finally {
                        if (!closed) setBusy(dialog, false)
                    }
                }
            }.show()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        binding.root.requestFocus()
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { dialog.dismiss() }
        }
        activity.lifecycle.addObserver(observer)
        dialog.setOnDismissListener {
            closed = true
            loadingMessage?.dismiss()
            request?.cancel()
            activity.lifecycle.removeObserver(observer)
            onDismiss?.invoke()
        }
    }

}
