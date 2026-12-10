package cn.partialy.pm.bluetoothlyric

enum class BluetoothLyricStage(val label: String) {
    DISABLED("功能关闭"), WAITING("等待已授权蓝牙输出"), LOADING("加载歌词"),
    ACTIVE("同步歌词中"), SUSPENDED("暂停或缓冲"), NO_LYRICS("当前歌曲无歌词"),
    TESTING("正在推送测试歌词"), FAILED("元数据更新失败")
}

data class BluetoothLyricState(
    val stage: BluetoothLyricStage = BluetoothLyricStage.DISABLED,
    val pushes: Int = 0,
    val deduplicated: Int = 0,
    val throttled: Int = 0,
    val failures: Int = 0,
    val lineCount: Int = 0,
)
