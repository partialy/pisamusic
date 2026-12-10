package cn.partialy.pm.player

import android.media.MediaMetadata as PlatformMetadata
import android.media.session.MediaController as PlatformController
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.bluetoothlyric.BluetoothLyricOutput
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** 验证系统 MediaSession bridge，而非直接断言车机 AVRCP 的最终渲染。 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class BluetoothLyricLegacyBridgeTest {
    @Test fun systemControllerReceivesUpdatedMetadataAndRestoresOriginal() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var player: ExoPlayer? = null
        var session: MediaSession? = null
        var controller: PlatformController? = null
        var callback: PlatformController.Callback? = null
        lateinit var proxy: BluetoothLyricSessionPlayer
        val pushed = CountDownLatch(1)
        val restored = CountDownLatch(1)
        try {
            instrumentation.runOnMainSync {
                val context = instrumentation.targetContext
                val p = ExoPlayer.Builder(context).build()
                player = p
                p.setMediaItem(MediaItem.Builder().setMediaId("test-song")
                    .setUri("https://example.invalid/test-song")
                    .setMediaMetadata(MediaMetadata.Builder().setTitle("原始标题").setArtist("原始歌手").build()).build())
                proxy = BluetoothLyricSessionPlayer(p)
                val s = MediaSession.Builder(context, proxy).setId("pm-bluetooth-lyric-test").build()
                session = s
                val c = PlatformController(context, s.platformToken)
                controller = c
                val listener = object : PlatformController.Callback() {
                    override fun onMetadataChanged(metadata: PlatformMetadata?) {
                        val title = metadata?.getString(PlatformMetadata.METADATA_KEY_TITLE)
                        val artist = metadata?.getString(PlatformMetadata.METADATA_KEY_ARTIST)
                        if (title == "测试歌词" && artist == "测试下一句") pushed.countDown()
                        if (title == "原始标题" && artist == "原始歌手" && pushed.count == 0L) restored.countDown()
                    }
                }
                callback = listener
                c.registerCallback(listener, Handler(Looper.getMainLooper()))
                assertTrue(proxy.updateOutput(BluetoothLyricOutput("test-song", "测试歌词", "测试下一句")))
            }
            assertTrue("系统媒体会话未收到歌词", pushed.await(5, TimeUnit.SECONDS))
            instrumentation.runOnMainSync {
                assertTrue(proxy.updateOutput(null))
                assertEquals("原始标题", player?.mediaMetadata?.title.toString())
            }
            assertTrue("系统媒体会话未恢复原始信息", restored.await(5, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync {
                callback?.let { controller?.unregisterCallback(it) }
                session?.release()
                player?.release()
            }
        }
    }
}
