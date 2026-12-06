package cn.partialy.pm.ui.mine

import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.network.cookie.MusicCookieManager
import cn.partialy.pm.network.cookie.ThirdPartyAccountState
import cn.partialy.pm.network.cookie.ThirdPartyAccountsRepository
import cn.partialy.pm.network.cookie.ThirdPartyLoginValidity
import cn.partialy.pm.network.cookie.WyCookieRepository
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.PmLoadingDialog
import cn.partialy.pm.ui.imageupload.ImageUploadController
import cn.partialy.pm.ui.message.PmMessage
import coil.imageLoader
import coil.load
import coil.request.CachePolicy
import coil.request.Disposable
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class MineHeaderBackgroundController(
    private val activity: FragmentActivity,
    private val owner: LifecycleOwner,
    private val imageView: ImageView,
    private val accounts: ThirdPartyAccountsRepository,
    private val wyRepository: WyCookieRepository,
    private val allowAmbientDefault: Boolean = false,
    private val onPhotoModeChanged: ((hasPhoto: Boolean) -> Unit)? = null,
) {
    private val store = MineHeaderBackgroundStore(activity.applicationContext)
    private var menu: BottomSheetDialog? = null
    private var updateJob: Job? = null
    private var imageRequest: Disposable? = null
    private var displayedSource: Any? = null
    private var closed = false
    private var lastReportedHasPhoto: Boolean? = null

    private data class BackgroundUpdate(val source: Any, val drawable: Drawable)

    val hasPhotoBackground: Boolean
        get() = !(allowAmbientDefault && store.isAmbientDefault())

    fun refresh() {
        if (closed || updateJob?.isActive == true) return
        val hasPhoto = hasPhotoBackground
        notifyPhotoModeIfNeeded(hasPhoto)
        if (!hasPhoto) {
            if (displayedSource == AMBIENT_SENTINEL) return
            displayedSource = AMBIENT_SENTINEL
            imageRequest?.dispose()
            imageRequest = null
            imageView.setImageDrawable(null)
            return
        }
        val source = currentSource()
        if (source == displayedSource) return
        displayedSource = source
        imageRequest?.dispose()
        imageRequest = imageView.load(source) {
            lifecycle(owner.lifecycle)
            placeholder(R.drawable.bg_mine_header)
            error(R.drawable.bg_mine_header)
            if (source is File) memoryCachePolicy(CachePolicy.DISABLED)
            listener(onError = { _, _ -> if (displayedSource == source) displayedSource = null })
        }
    }

    fun showOptions(pickImage: () -> Unit) {
        if (closed || menu?.isShowing == true || updateJob?.isActive == true) return
        val wyAccount = currentWyAccount()
        val items = buildList {
            if (wyAccount != null) {
                add(ActionMenuItem(R.drawable.third_party_wy, activity.getText(R.string.mine_background_use_wy)) {
                    useWy(wyAccount)
                })
            }
            add(ActionMenuItem(R.drawable.ic_image_24, activity.getText(R.string.mine_background_upload)) {
                if (!closed) pickImage()
            })
            if (allowAmbientDefault && hasPhotoBackground) {
                add(ActionMenuItem(R.drawable.ic_refresh_24, activity.getText(R.string.mine_background_reset_ambient)) {
                    useAmbientDefault()
                })
            }
        }
        menu = ActionMenuBottomSheet.show(
            activity = activity,
            items = items,
            bindHeader = { root ->
                val cover = root.findViewById<ImageView>(R.id.songInfoCoverView)
                val drawable = imageView.drawable?.constantState?.newDrawable(cover.resources)?.mutate()
                if (drawable != null) {
                    cover.setImageDrawable(drawable)
                } else {
                    cover.setImageResource(R.drawable.bg_mine_header)
                }
                root.findViewById<TextView>(R.id.songInfoTitleView).setText(R.string.mine_background_change)
                root.findViewById<TextView>(R.id.songInfoArtistView).isVisible = false
            },
            onDismiss = { menu = null },
        )
    }

    private fun useAmbientDefault() {
        if (closed || updateJob?.isActive == true) return
        store.useAmbientDefault()
        refresh()
        PmMessage.success(activity, R.string.mine_background_ambient_updated)
    }

    private fun notifyPhotoModeIfNeeded(hasPhoto: Boolean) {
        if (lastReportedHasPhoto == hasPhoto) return
        lastReportedHasPhoto = hasPhoto
        onPhotoModeChanged?.invoke(hasPhoto)
    }

    fun importImage(uri: Uri) = update(R.string.image_upload_processing) {
        val bitmap = store.importImage(uri)
        val image = store.customImage() ?: throw MineBackgroundException(R.string.mine_background_failed)
        BackgroundUpdate(image, BitmapDrawable(imageView.resources, bitmap))
    }

    private fun useWy(expected: ThirdPartyAccountState) = update {
        val url = wyBackgroundUrl(expected) ?: throw MineBackgroundException(R.string.mine_background_wy_unavailable)
        val request = ImageRequest.Builder(activity)
            .data(url)
            .size(imageView.width.coerceAtLeast(1), imageView.height.coerceAtLeast(1))
            .lifecycle(owner.lifecycle)
            .build()
        val result = activity.imageLoader.execute(request) as? SuccessResult
            ?: throw MineBackgroundException(R.string.mine_background_failed)
        withContext(Dispatchers.IO) {
            val account = currentWyAccount()
            if (account == null || account.sessionKey != expected.sessionKey || wyBackgroundUrl(account) != url) {
                throw MineBackgroundException(R.string.mine_background_wy_unavailable)
            }
            store.useWyBackground()
        }
        BackgroundUpdate(url, result.drawable)
    }

    private fun update(
        @StringRes loadingMessage: Int = R.string.mine_background_loading,
        change: suspend () -> BackgroundUpdate,
    ) {
        if (closed || activity.isFinishing || activity.isDestroyed || updateJob?.isActive == true) return
        updateJob = owner.lifecycleScope.launch {
            val loading = PmLoadingDialog.show(
                activity = activity,
                message = activity.getText(loadingMessage),
                timeoutMs = null,
                useBrandAnimation = true,
            )
            val error = try {
                val result = withTimeoutOrNull(90_000L) { change() }
                    ?: throw MineBackgroundException(R.string.mine_background_timeout)
                if (result.source == currentSource()) {
                    imageRequest?.dispose()
                    imageView.setImageDrawable(result.drawable)
                    displayedSource = result.source
                    notifyPhotoModeIfNeeded(hasPhotoBackground)
                }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failure
            } finally {
                loading.dismiss()
                updateJob = null
                refresh()
            }
            when (error) {
                null -> PmMessage.success(activity, R.string.mine_background_updated)
                is ImageUploadController.ProcessingException -> PmMessage.error(activity, error.message, durationMs = 4_000L)
                is MineBackgroundException -> PmMessage.error(activity, error.messageRes)
                else -> PmMessage.error(activity, R.string.mine_background_failed)
            }
        }
    }

    fun close() {
        closed = true
        menu?.dismiss()
        updateJob?.cancel()
        imageRequest?.dispose()
    }

    private fun currentSource(): Any = store.customImage()
        ?: currentWyAccount()?.let(::wyBackgroundUrl)
        ?: R.drawable.bg_mine_header

    private fun currentWyAccount(): ThirdPartyAccountState? = accounts.states.value.firstOrNull {
        it.source == MusicCookieManager.SOURCE_WY && it.loggedIn && it.validity != ThirdPartyLoginValidity.EXPIRED
    }?.takeIf { wyRepository.hasCookie() }

    private fun wyBackgroundUrl(account: ThirdPartyAccountState): String? {
        val url = account.profile?.backgroundUrl?.trim()?.toHttpUrlOrNull() ?: return null
        return if (!url.isHttps && url.host.endsWith(".music.126.net")) {
            url.newBuilder().scheme("https").build().toString()
        } else url.toString()
    }

    private companion object {
        val AMBIENT_SENTINEL = Any()
    }
}
