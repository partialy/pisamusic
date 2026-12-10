package cn.partialy.pm.bluetoothlyric

enum class TriggerMode(val label: String) { DEVICE("指定设备"), AUTO("自动识别"), MANUAL("手动开启") }
enum class DisplayMode(val label: String) { TITLE("标题歌词"), ARTIST("歌手栏歌词"), DUAL("双行歌词") }
enum class DualLineMode(val label: String) { NEXT("下一句"), TRANSLATION("翻译") }
enum class InterludeMode(val label: String) { SONG("歌曲信息"), MUSIC("音乐符号"), LAST("保留上一句") }

data class BluetoothLyricConfig(
    val enabled: Boolean = false,
    val triggerMode: TriggerMode = TriggerMode.DEVICE,
    val displayMode: DisplayMode = DisplayMode.TITLE,
    val dualLineMode: DualLineMode = DualLineMode.NEXT,
    val offsetMs: Long = 0,
    val minUpdateIntervalMs: Long = 500,
    val interludeMode: InterludeMode = InterludeMode.SONG,
    val restoreOnPause: Boolean = true,
) {
    fun normalized() = copy(offsetMs = offsetMs.coerceIn(-3000, 3000),
        minUpdateIntervalMs = minUpdateIntervalMs.takeIf { it in setOf(250L, 500L, 1000L, 1500L) } ?: 500L)
}

data class BluetoothLyricOutput(val mediaId: String, val title: String?, val artist: String?)
