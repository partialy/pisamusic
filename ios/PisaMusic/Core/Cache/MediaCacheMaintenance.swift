import Foundation

/// 缓存管理入口负责同步磁盘与加载器中的内存层。
enum MediaCacheMaintenance {
    static func applyPreferences() async {
        let preferences = PreferenceStore.shared
        let limits = MediaCacheLimits(imageMB: preferences.value(PreferenceKeys.imageCacheMB), audioMB: preferences.value(PreferenceKeys.audioCacheMB))
        await MediaCacheStore.shared.configure(limits: limits, audioEnabled: preferences.value(PreferenceKeys.audioCacheEnabled))
    }

    static func clear(_ kinds: [MediaCacheKind]) async {
        if kinds.contains(.images) { ArtworkLoader.shared.clearMemory() }
        for kind in kinds { await MediaCacheStore.shared.clear(kind) }
        if kinds.contains(.images) { ArtworkLoader.shared.clearMemory() }
    }
}
