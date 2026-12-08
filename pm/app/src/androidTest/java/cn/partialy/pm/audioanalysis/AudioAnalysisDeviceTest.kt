package cn.partialy.pm.audioanalysis

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.audioanalysis.model.*
import cn.partialy.pm.audioeffect.DspAudioSink
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Actual Android Media3 decoder / AudioTrack / JTransforms test; no network or microphone. */
@RunWith(AndroidJUnit4::class)
@UnstableApi
class AudioAnalysisDeviceTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private fun await(timeoutMs: Long, description: String, predicate: ()->Boolean) {
        val end=System.nanoTime()+timeoutMs*1_000_000L
        while(System.nanoTime()<end && !predicate()) Thread.sleep(25)
        assertTrue(description,predicate())
    }

    @Test fun realAudioSinkAnalysisAndLifecycle() {
        val context=instrumentation.targetContext
        val file=File(context.cacheDir,"audio-analysis-test.wav")
        writeWave(file)
        val manager=AudioAnalysisManager()
        val subscription=manager.subscribe(AudioAnalysisCapability.entries.toSet())
        var player: ExoPlayer? = null
        try {
            instrumentation.runOnMainSync {
                val factory=object: DefaultRenderersFactory(context) {
                    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                        enableAudioTrackPlaybackParams: Boolean): AudioSink =
                        DspAudioSink(DefaultAudioSink.Builder(context).setEnableFloatOutput(false).build(),manager)
                }
                player=ExoPlayer.Builder(context,factory).build()
                player!!.addListener(object: Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) { manager.setPlaying(isPlaying) }
                    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,reason: Int) { manager.invalidate() }
                })
                player!!.volume=0f
                player!!.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                player!!.prepare()
                player!!.play()
            }
            await(8000,"real PCM frame not available: ${manager.status.value}") {
                val frame=manager.currentFrame()
                frame.isValid && frame.spectrumSize==64 && frame.waveformSize==256 && frame.rms>0.01f
            }
            val first=manager.currentFrame()
            assertEquals(24000,first.sampleRate)
            assertTrue(first.low>first.high)
            assertTrue(manager.status.value.state!=AudioAnalysisState.ERROR)
            val initialGeneration=first.streamGeneration
            // Actual decoder seek and sink flush must not expose prior frames.
            instrumentation.runOnMainSync { player!!.seekTo(1000L) }
            await(8000,"new generation not observed") {
                val frame=manager.currentFrame()
                frame.isValid && frame.streamGeneration!=initialGeneration && frame.rms>0.01f
            }
            instrumentation.runOnMainSync { player!!.pause() }
            await(3000,"pause did not invalidate visual frame") { !manager.currentFrame().isValid }
            subscription.close()
            await(3000,"consumer not released") { manager.status.value.state==AudioAnalysisState.IDLE }
        } finally {
            subscription.close()
            instrumentation.runOnMainSync { player?.release() }
            file.delete()
        }
    }

    private fun writeWave(file: File) {
        val rate=24000
        val frames=rate*20
        val buffer=ByteBuffer.allocate(44+frames*2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36+frames*2).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
        buffer.putInt(rate).putInt(rate*2).putShort(2).putShort(16)
        buffer.put("data".toByteArray()).putInt(frames*2)
        repeat(frames) { i ->
            val phase=(i%(rate/2)).toDouble()/rate
            val value=(sin(2*PI*100*i/rate)*exp(-phase*32)*.8*32767).toInt().toShort()
            buffer.putShort(value)
        }
        file.writeBytes(buffer.array())
    }
}
