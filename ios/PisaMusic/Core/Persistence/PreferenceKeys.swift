import Foundation

enum PreferenceKeys {
    static let appearance = PreferenceKey<AppAppearance>.raw("appearance", AppAppearance.system)
    static let phonePreviewEnabled = PreferenceKey("pisa.phoneLayoutPreview", false)
    static let keepScreenOn = PreferenceKey("pisa.settings.playback.keepScreenOn", false)
    static let autoNextNoSource = PreferenceKey("pisa.settings.playback.autoNextNoSource", true)
    static let downloadQuality = PreferenceKey<AudioQualityOption>.raw("pisa.settings.download.quality", AudioQualityOption.lossless)
    static let downloadLyrics = PreferenceKey("pisa.settings.download.lyrics", true)
    static let writeCover = PreferenceKey("pisa.settings.download.cover", true)
    static let writeTags = PreferenceKey("pisa.settings.download.tags", true)
    static let writeLyrics = PreferenceKey("pisa.settings.download.embeddedLyrics", false)
    static let showTranslation = PreferenceKey("pisa.player.showTranslation", true)
    static let lyricsExpanded = PreferenceKey("pisa.player.lyricsExpanded", false)
    static let remainingTimeMode = PreferenceKey("pisa.player.remainingTimeMode", true)
    static let showRomanization = PreferenceKey("pisa.player.showRomanization", false)
    static let style = PreferenceKey<PlayerLyricStyle>.raw("pisa.player.lyrics.style", PlayerLyricStyle.standard)
    static let inactiveOpacity = PreferenceKey("pisa.player.lyrics.inactiveOpacity", 0.38)
    static let inactiveBlur = PreferenceKey("pisa.player.lyrics.inactiveBlur", true)
    static let outroEnabled = PreferenceKey("pisa.player.lyrics.outroEnabled", true)
    static let wordTiming = PreferenceKey("pisa.player.lyrics.wordTiming", true)
    static let wordScale = PreferenceKey("pisa.player.lyrics.wordScale", false)
    static let blurStrength = PreferenceKey("pisa.player.lyrics.blurStrength", 3.0)
    static let fontSize = PreferenceKey("pisa.player.lyrics.fontSize", 28.0)
    static let alignment = PreferenceKey<PlayerLyricAlignment>.raw("pisa.player.lyrics.alignment", PlayerLyricAlignment.leading)
    static let framesPerSecond = PreferenceKey("pisa.player.lyrics.fps", 0)
    static let parameterData = PreferenceKey<[String: PlayerLyricStyleParameters]>.json("pisa.player.lyrics.parameters", [:])
    static let searchSource = PreferenceKey("pisa.search.source", "")
    static let playMode = PreferenceKey<PlayMode>.raw("pisa.playback.mode", .order)
    static let volume = PreferenceKey("pisa.playback.volume", 0.68)
    static let tuning = PreferenceKey<PlaybackTuning>.json("pisa.playback.tuning", .init())
    static let flowBackground = PreferenceKey<FlowBackgroundConfig>.json("pisa.playback.flowBackground", .init())
    static let imageCacheMB = PreferenceKey("pisa.cache.images.limitMB", 500)
    static let audioCacheMB = PreferenceKey("pisa.cache.audio.limitMB", 1024)
    static let audioCacheEnabled = PreferenceKey("pisa.cache.audio.enabled", true)
    static let thirdPartyAutoRefresh = PreferenceKey("pisa.thirdParty.autoRefresh", false)
    static let thirdPartyLastRefreshAt = PreferenceKey("pisa.thirdParty.lastRefreshAt", 0.0)
    static let thirdPartyLastResult = PreferenceKey("pisa.thirdParty.lastResult", "暂无")
    static func searchHistory(_ environment: APIEnvironment) -> PreferenceKey<[String]> {
        .init("pisa.search.history.\(environment.rawValue)", [])
    }
    static func agreement(_ environment: APIEnvironment) -> PreferenceKey<Int> {
        .init("pisa.startup.agreement.\(environment.rawValue)", 0)
    }
    static func readAnnouncements(_ environment: APIEnvironment) -> PreferenceKey<[String]> {
        .init("pisa.startup.readAnnouncements.\(environment.rawValue)", [])
    }
    static func signedOut(_ environment: APIEnvironment) -> PreferenceKey<Bool> {
        .init("account.signedOut.\(environment.rawValue)", false)
    }
    static func qualities(_ environment: APIEnvironment) -> PreferenceKey<[String: String]> {
        .init("pisa.playback.quality.\(environment.rawValue)", [:])
    }
    static func defaultQuality(_ environment: APIEnvironment) -> PreferenceKey<AudioQualityOption> {
        .raw("pisa.playback.defaultQuality.\(environment.rawValue)", .high)
    }
}
