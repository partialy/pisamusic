package cn.partialy.pm.audioeffect.model

/** PM 自有调校，稳定 ID；不依赖外部预设或在线数据。 */
object DspMvpPresets {
    val ids = setOf("mvp_hifi", "mvp_headphone", "mvp_hall", "mvp_warm")
    fun builtIns(): List<DspPreset> = listOf(
        DspPreset("mvp_hifi", "清透 HiFi", DspConfig(
            tone=ToneConfig(bassBoost=160,vocalClarity=230,trebleAir=180,deEsser=120)), true),
        DspPreset("mvp_headphone", "耳机自然声场", DspConfig(
            spatial=SpatialConfig(width=200,crossfeed=360,bassProtectHz=120,depth=120)), true),
        DspPreset("mvp_hall", "音乐大厅", DspConfig(
            spatial=SpatialConfig(width=280,depth=220,bassProtectHz=180),
            reverb=ReverbConfig(ReverbMode.HALL,350,24,420)), true),
        DspPreset("mvp_warm", "温暖模拟", DspConfig(
            tone=ToneConfig(bassBoost=180,analogWarmth=450,deEsser=220)), true)
    )
}
