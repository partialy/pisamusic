package cn.partialy.pm.ui.home

import cn.partialy.pm.ui.message.PmMessage
import android.animation.ObjectAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import androidx.core.view.doOnAttach
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.HomeMiniPlayerBinding
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.player.PlayerCoverTransitionSpec
import cn.partialy.pm.ui.widget.PlaybackButtonStateRenderer
import cn.partialy.pm.ui.widget.PmFeatheredGlassView
import cn.partialy.pm.utils.AudioEmbeddedArtReader
import cn.partialy.pm.utils.SettingsPrefs
import cn.partialy.pm.utils.SongCoverUrl
import coil.dispose
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shared mini player bar (cover, title, play, queue) used on home and search.
 */
class HomeMiniPlayerBinder internal constructor(
    private val activity: BaseActivity,
    private val mini: HomeMiniPlayerBinding,
    private val musicController: MusicController,
    transitionCompanionsProvider: () -> List<MiniPlayerPageTransition.CompanionTarget> = { emptyList() },
    bounceOnEnter: Boolean = true,
) {
    constructor(
        activity: BaseActivity,
        mini: HomeMiniPlayerBinding,
        musicController: MusicController,
    ) : this(activity, mini, musicController, { emptyList() }, true)

    private val pageTransition = activity.bindMiniPlayerPage(
        card = mini.miniPlayerCard,
        companionsProvider = transitionCompanionsProvider,
        bounceOnEnter = bounceOnEnter,
    )
    private val defaultCardElevation = mini.miniPlayerCard.cardElevation
    private var coverRotationAnimator: ObjectAnimator? = null
    private var coverReadJob: Job? = null
    private val playbackButtonStateRenderer = PlaybackButtonStateRenderer(mini.miniPlayerPlayButton, animated = false)
    private var observedOwner: LifecycleOwner? = null
    private val hostResumeObserver = object : DefaultLifecycleObserver {
        override fun onResume(owner: LifecycleOwner) {
            PlayerCoverTransitionSpec.restoreMiniHostIfIdle(
                coverView = mini.miniPlayerCover,
                miniCardView = mini.miniPlayerCard,
                defaultOverlapPx = activity.resources.getDimension(R.dimen.home_mini_player_overlap),
            )
            applyMiniPlayerGlassAppearance()
        }
    }

    init {
        applyMiniPlayerGlassAppearance()
        if (!mini.miniPlayerCard.isAttachedToWindow) {
            mini.miniPlayerCard.doOnAttach { applyMiniPlayerGlassAppearance() }
        }
    }

    fun setupClicks() {
        mini.miniPlayerCard.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            PlayerActivity.startFromMiniCover(
                context = activity,
                coverView = mini.miniPlayerCover,
                miniCardView = mini.miniPlayerCard,
            )
        }
        mini.miniPlayerPlayButton.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            activity.lifecycleScope.launch {
                if (musicController.currentSong.value == null) {
                    PmMessage.warning(activity, R.string.home_no_playable_song)
                    return@launch
                }
                musicController.togglePlayPause()
            }
        }
        mini.miniPlayerQueueButton.setOnClickListener {
            if (!pageTransition.acceptsClicks) return@setOnClickListener
            PlayerActivity.startFromMiniCover(
                context = activity,
                coverView = mini.miniPlayerCover,
                miniCardView = mini.miniPlayerCard,
            )
        }
    }

    fun startObserving(owner: LifecycleOwner) {
        observedOwner?.lifecycle?.removeObserver(hostResumeObserver)
        observedOwner = owner
        owner.lifecycle.addObserver(hostResumeObserver)
        owner.lifecycleScope.launch {
            musicController.currentSong.collect { song ->
                coverReadJob?.cancel()
                coverReadJob = null
                coverRotationAnimator?.cancel()
                coverRotationAnimator = null
                mini.miniPlayerCover.rotation = 0f
                if (song == null) {
                    mini.miniPlayerSongTitle.text = activity.getString(R.string.home_mini_player_hint)
                    mini.miniPlayerCover.load(R.drawable.default_music_cover)
                } else {
                    mini.miniPlayerSongTitle.text = buildSongArtistText(song.name, song.artist)
                    if (song.type == SongType.LOCAL && song.embeddedCoverArt?.isNotEmpty() != true) {
                        mini.miniPlayerCover.dispose()
                        // 队列按需读取本地封面，切歌时取消未完成的旧请求。
                        coverReadJob = launch {
                            val artwork = withContext(Dispatchers.IO) {
                                AudioEmbeddedArtReader.readEmbeddedCoverBytes(activity, song.id)
                            }
                            if (musicController.currentSong.value === song) {
                                val resolved = song.embeddedCoverArt?.takeIf { it.isNotEmpty() } ?: artwork
                                loadCover(resolved, keepPrevious = true)
                            }
                        }
                    } else {
                        loadCover(
                            SongCoverUrl.getSongCoverData(song, SongCoverUrl.SIZE_SMALL),
                            keepPrevious = song.type == SongType.LOCAL,
                        )
                    }
                }
                // A seamless track transition may not emit another playback-state event.
                updateCoverRotation()
            }
        }
        owner.lifecycleScope.launch {
            combine(
                musicController.playbackState,
                musicController.isPlaying,
            ) { playbackState, isPlaying -> playbackState to isPlaying }
                .collect { (playbackState, isPlaying) ->
                    playbackButtonStateRenderer.render(playbackState, isPlaying)
                    mini.miniPlayerPlayButton.imageTintList = ColorStateList.valueOf(
                        ContextCompat.getColor(activity, R.color.home_mini_player_title),
                    )
                    updateCoverRotation()
                }
        }
    }

    fun onDestroy() {
        observedOwner?.lifecycle?.removeObserver(hostResumeObserver)
        observedOwner = null
        coverReadJob?.cancel()
        coverReadJob = null
        mini.miniPlayerGlassView.bindBackdropSource(null, null)
        mini.miniPlayerCover.dispose()
        playbackButtonStateRenderer.release()
        coverRotationAnimator?.cancel()
        coverRotationAnimator = null
    }

    private fun applyMiniPlayerGlassAppearance() {
        val glass = mini.miniPlayerGlassView
        val card = mini.miniPlayerCard
        val enabled = SettingsPrefs.isMiniPlayerFrostedGlassEnabled(activity)
        if (enabled) {
            card.setCardBackgroundColor(Color.TRANSPARENT)
            card.cardElevation = 0f
            card.foreground = ContextCompat.getDrawable(activity, R.drawable.bg_mini_player_glass_stroke)
            glass.featherEdge = PmFeatheredGlassView.FeatherEdge.NONE
            glass.edgeFeatherEnabled = false
            glass.frostedGlassEnabled = true
            glass.setSurfaceColors(
                tintColor = ContextCompat.getColor(activity, R.color.mini_player_glass_surface),
                fallbackColor = ContextCompat.getColor(activity, R.color.home_mini_player_bg),
            )
            glass.glassProgress = 1f
            glass.visibility = View.VISIBLE
            val (source, excludeBranch) = findBackdropSourceAndExclude(card)
            glass.bindBackdropSource(source, excludeBranch)
            glass.notifyBackdropChanged()
        } else {
            glass.bindBackdropSource(null, null)
            glass.glassProgress = 0f
            glass.visibility = View.GONE
            card.setCardBackgroundColor(ContextCompat.getColor(activity, R.color.home_mini_player_bg))
            card.cardElevation = defaultCardElevation
            card.foreground = null
        }
    }

    private fun findBackdropSourceAndExclude(card: View): Pair<View?, View?> {
        var branch: View = card
        var parent = card.parent as? ViewGroup
        // 跳过仅包裹 miniPlayerCard 的单子层（如 miniPlayerHost），找到真实含背景兄弟内容的根容器。
        while (parent != null && parent.childCount <= 1) {
            branch = parent
            parent = parent.parent as? ViewGroup
        }
        return parent to branch
    }

    private fun loadCover(data: Any?, keepPrevious: Boolean) = with(mini.miniPlayerCover) {
        val previous = drawable.takeIf { keepPrevious }
        load(data) {
            if (previous != null) placeholder(previous) else placeholder(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
        }
    }

    private fun updateCoverRotation() {
        if (musicController.currentSong.value != null && musicController.isPlaying.value) {
            if (coverRotationAnimator == null) {
                coverRotationAnimator = ObjectAnimator.ofFloat(
                    mini.miniPlayerCover,
                    "rotation",
                    0f,
                    360f,
                ).apply {
                    duration = 20_000L
                    repeatCount = ObjectAnimator.INFINITE
                    interpolator = LinearInterpolator()
                }
            }
            when {
                coverRotationAnimator?.isPaused == true -> coverRotationAnimator?.resume()
                coverRotationAnimator?.isStarted != true -> coverRotationAnimator?.start()
            }
        } else {
            coverRotationAnimator?.pause()
        }
    }

    private fun buildSongArtistText(songName: String, artistName: String): CharSequence {
        val separator = " - "
        val text = "$songName$separator$artistName"
        val titleColor = ContextCompat.getColor(activity, R.color.home_mini_player_title)
        val subtitleColor = ContextCompat.getColor(activity, R.color.home_mini_player_subtitle)

        return SpannableStringBuilder(text).apply {
            setSpan(ForegroundColorSpan(titleColor), 0, songName.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), 0, songName.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(
                ForegroundColorSpan(subtitleColor),
                songName.length + separator.length,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
}
