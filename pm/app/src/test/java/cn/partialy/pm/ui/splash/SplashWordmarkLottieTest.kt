package cn.partialy.pm.ui.splash

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SplashWordmarkLottieTest {

    @Test
    fun `全部8个字标Lottie的17个笔画关键帧在LottieAndroid下收笔透明度均为100`() {
        val rawDirs = listOf("raw", "raw-night")
        val themes = listOf("sky", "violet", "emerald", "rose")
        val resRoot = resolveResRoot()

        for (dir in rawDirs) {
            for (theme in themes) {
                val file = File(resRoot, "$dir/pm_splash_wordmark_$theme.json")
                assertTrue("缺少文件: ${file.absolutePath}", file.isFile)

                val root = JsonParser.parseString(file.readText(Charsets.UTF_8)).asJsonObject
                val op = root.get("op").asInt
                val layers = root.getAsJsonArray("assets")
                    .get(0).asJsonObject
                    .getAsJsonArray("layers")

                var strokeCount = 0
                for (layerEl in layers) {
                    val shapes = layerEl.asJsonObject.getAsJsonArray("shapes")
                    for (shapeEl in shapes) {
                        val items = shapeEl.asJsonObject.getAsJsonArray("it")
                        for (itemEl in items) {
                            val item = itemEl.asJsonObject
                            if (item.get("ty")?.asString != "st") continue
                            strokeCount++
                            val opacity = item.getAsJsonObject("o")
                            if (opacity.get("a").asInt == 0) {
                                assertEquals("${file.name} 静态笔画透明度应为 100", 100, opacity.get("k").asInt)
                            } else {
                                val keyframes = opacity.getAsJsonArray("k")
                                // Lottie-Android KeyframesParser.setEndFrames 会移除末尾无 endValue 的帧，
                                // 因此 Hold 关键帧至少需要 3 帧：[t=0->0(h=1), t=t0->100(h=1), t=op->100]
                                assertTrue(
                                    "${file.name} 动态笔画关键帧长度应 >= 3，实际=${keyframes.size()}",
                                    keyframes.size() >= 3,
                                )
                                val last = keyframes.get(keyframes.size() - 1).asJsonObject
                                val prev = keyframes.get(keyframes.size() - 2).asJsonObject
                                assertEquals("${file.name} 末帧时间应等于 op", op, last.get("t").asInt)
                                assertEquals(
                                    "${file.name} 末帧透明度应为 100",
                                    100,
                                    last.getAsJsonArray("s").get(0).asInt,
                                )
                                assertEquals(
                                    "${file.name} 倒数第二帧透明度应为 100",
                                    100,
                                    prev.getAsJsonArray("s").get(0).asInt,
                                )
                            }
                        }
                    }
                }
                assertEquals("${file.name} 笔画数应为 17", 17, strokeCount)
            }
        }
    }

    private fun resolveResRoot(): File {
        val candidates = listOf(
            File("app/src/main/res"),
            File("src/main/res"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("无法定位 src/main/res 目录，当前工作目录=${File(".").absolutePath}")
    }
}
