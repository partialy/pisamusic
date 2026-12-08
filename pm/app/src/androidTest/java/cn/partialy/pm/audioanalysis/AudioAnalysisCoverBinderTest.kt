package cn.partialy.pm.audioanalysis

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.ContextThemeWrapper
import android.widget.ImageView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.partialy.pm.R
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.audioanalysis.AudioAnalysisCoverBinder
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioAnalysisCoverBinderTest {
    @Test fun localCoverUsesSharedBindingAndSwitchToRemoteClearsIt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = ContextThemeWrapper(instrumentation.targetContext, R.style.Theme_Pm)
        val local = SongInfo("local-test", SongType.LOCAL, "Local", "", "")
        val image = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val bytes = ByteArrayOutputStream().use {
            image.compress(Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
        image.recycle()
        val online = SongInfo("online-test", SongType.KG, "Online", "", "", embeddedCoverArt = bytes)
        lateinit var view: ImageView
        lateinit var binder: AudioAnalysisCoverBinder
        try {
            instrumentation.runOnMainSync {
                view = ImageView(context)
                binder = AudioAnalysisCoverBinder(view)
                binder.bind(local)
                val binding = view.getTag(R.id.tag_local_media_cover_binding)
                assertNotNull(binding)
                assertNotNull(view.drawable)
                binder.bind(local)
                assertSame(binding, view.getTag(R.id.tag_local_media_cover_binding))
                binder.bind(online)
                assertNull(view.getTag(R.id.tag_local_media_cover_binding))
            }
            val deadline = System.nanoTime() + 5_000_000_000L
            var loaded = false
            while (!loaded && System.nanoTime() < deadline) {
                instrumentation.runOnMainSync {
                    loaded = (view.drawable as? BitmapDrawable)?.bitmap?.getPixel(0, 0) == Color.RED
                }
                if (!loaded) Thread.sleep(25)
            }
            assertTrue("online artwork was not displayed", loaded)
            instrumentation.runOnMainSync {
                binder.bind(null)
                assertNotNull(view.drawable)
                assertNull(view.getTag(R.id.tag_local_media_cover_binding))
                binder.bind(local)
                binder.dispose()
                assertNull(view.getTag(R.id.tag_local_media_cover_binding))
            }
        } finally {
            instrumentation.runOnMainSync { binder.dispose() }
        }
    }
}
