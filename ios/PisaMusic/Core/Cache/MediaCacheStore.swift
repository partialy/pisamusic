import Foundation
import CryptoKit

nonisolated enum MediaCacheKind: String, CaseIterable, Sendable {
    case audio, images, lyrics

    var lifetime: TimeInterval {
        switch self {
        case .audio, .lyrics: 7 * 86400
        case .images: 14 * 86400
        }
    }
}

nonisolated struct MediaCacheKey: Sendable {
    let kind: MediaCacheKind
    let digest: String

    init(_ kind: MediaCacheKind, _ identity: String) {
        self.kind = kind
        digest = SHA256.hash(data: Data(identity.utf8)).map { String(format: "%02x", $0) }.joined()
    }
}

nonisolated struct MediaCacheValue: Sendable {
    let data: Data
    let expires: Date
}

/// 文件内容及 SQLite 索引由同一 actor 维护；启动即使用持久容量，缩减容量立即执行 LRU。
actor MediaCacheStore {
    @MainActor static let shared = MediaCacheStore(
        root: URL.cachesDirectory.appending(path: "PisaMusic").appending(path: APIEnvironment.current.rawValue),
        limits: .init(imageMB: PreferenceStore.shared.value(PreferenceKeys.imageCacheMB),
                      audioMB: PreferenceStore.shared.value(PreferenceKeys.audioCacheMB)),
        audioEnabled: PreferenceStore.shared.value(PreferenceKeys.audioCacheEnabled)
    )

    private let root: URL
    private var limits: MediaCacheLimits
    private var index: CacheIndex?
    private var generations: [MediaCacheKind: UInt64] = [:]
    private var lastExpiryCheck: [MediaCacheKind: Date] = [:]
    private var retryAfter = Date.distantPast
    private var audioEnabled: Bool

    init(root: URL, limits: MediaCacheLimits = .init(), audioEnabled: Bool = true) {
        self.root = root
        self.limits = limits
        self.audioEnabled = audioEnabled
    }

    func configure(limits: MediaCacheLimits, audioEnabled: Bool) {
        self.limits = limits
        if self.audioEnabled != audioEnabled {
            self.audioEnabled = audioEnabled
            invalidateWrites(.audio)
        }
        if let db = open() {
            for kind in MediaCacheKind.allCases { prune(kind, database: db) }
        }
    }

    func invalidateWrites(_ kind: MediaCacheKind) { generations[kind, default: 0] &+= 1 }
    func generation(_ kind: MediaCacheKind) -> UInt64 { generations[kind, default: 0] }

    private func open() -> CacheIndex? {
        if let index { return index }
        guard Date() >= retryAfter else { return nil }
        do {
            for kind in MediaCacheKind.allCases {
                try FileManager.default.createDirectory(at: folder(kind), withIntermediateDirectories: true)
            }
            let database = try CacheIndex(url: root.appending(path: "index.sqlite"))
            index = database
            for kind in MediaCacheKind.allCases {
                reconcile(kind, database: database, removeOrphans: true)
                prune(kind, database: database)
            }
            return database
        } catch {
            retryAfter = .now.addingTimeInterval(30)
            return nil
        }
    }

    private func folder(_ kind: MediaCacheKind) -> URL { root.appending(path: kind.rawValue) }
    private func file(_ kind: MediaCacheKind, _ digest: String) -> URL { folder(kind).appending(path: digest) }

    func data(for key: MediaCacheKey) -> Data? { entry(for: key)?.data }

    func entry(for key: MediaCacheKey) -> MediaCacheValue? {
        guard key.kind != .audio || audioEnabled else { return nil }
        guard let db = open(), let entry = try? db.entry(key) else { return nil }
        guard entry.expires > Date().timeIntervalSince1970,
              let data = try? Data(contentsOf: file(key.kind, key.digest)), data.count == entry.size else {
            remove(key, database: db)
            return nil
        }
        try? db.touch(key)
        return .init(data: data, expires: Date(timeIntervalSince1970: entry.expires))
    }

    func put(_ data: Data, for key: MediaCacheKey, generation: UInt64, lifetime: TimeInterval? = nil) {
        let ttl = lifetime ?? key.kind.lifetime
        guard key.kind != .audio || audioEnabled, ttl.isFinite, ttl > 0,
              generation == self.generation(key.kind), !data.isEmpty,
              data.count <= min(limits.capacity(key.kind), 16 * 1024 * 1024), let db = open() else { return }
        let target = file(key.kind, key.digest)
        do {
            try data.write(to: target, options: .atomic)
            do { try db.put(key, size: Int64(data.count), expires: Date().timeIntervalSince1970 + ttl) }
            catch { try? FileManager.default.removeItem(at: target); throw error }
            let overCapacity = try db.total(key.kind) > limits.capacity(key.kind)
            if Date().timeIntervalSince(lastExpiryCheck[key.kind] ?? .distantPast) > 60 || overCapacity {
                prune(key.kind, database: db)
            }
        } catch { }
    }

    func remove(_ key: MediaCacheKey) {
        if let db = open() { remove(key, database: db) }
    }

    private func remove(_ key: MediaCacheKey, database: CacheIndex) {
        try? FileManager.default.removeItem(at: file(key.kind, key.digest))
        try? database.remove(key)
    }

    private func reconcile(_ kind: MediaCacheKind, database: CacheIndex, removeOrphans: Bool = false) {
        guard let rows = try? database.all(kind), let files = try? FileManager.default.contentsOfDirectory(at: folder(kind), includingPropertiesForKeys: nil) else { return }
        let known = Set(rows.map(\.key))
        let names = Set(files.map(\.lastPathComponent))
        if removeOrphans {
            for url in files where !known.contains(url.lastPathComponent) { try? FileManager.default.removeItem(at: url) }
        }
        try? database.remove(kind, keys: Array(known.subtracting(names)))
    }

    private func prune(_ kind: MediaCacheKind, database: CacheIndex) {
        do {
            let expired = try database.expired(kind)
            evict(kind, rows: expired, database: database)
            lastExpiryCheck[kind] = .now
            var excess = try database.total(kind) - limits.capacity(kind)
            while excess > 0 {
                let previousExcess = excess
                let rows = try database.oldest(kind)
                guard !rows.isEmpty else { break }
                var remove: [CacheIndex.Row] = []
                for row in rows where excess > 0 {
                    remove.append(row)
                    excess -= row.size
                }
                evict(kind, rows: remove, database: database)
                let remaining = try database.total(kind) - limits.capacity(kind)
                // 数据库或磁盘故障时终止，避免反复扫描。
                if remaining >= previousExcess { break }
                excess = remaining
            }
        } catch { }
    }

    private func evict(_ kind: MediaCacheKind, rows: [CacheIndex.Row], database: CacheIndex) {
        guard !rows.isEmpty else { return }
        for row in rows { try? FileManager.default.removeItem(at: file(kind, row.key)) }
        try? database.remove(kind, keys: rows.map(\.key))
    }

    func usage() -> [MediaCacheKind: Int64] {
        guard let db = open() else { return [:] }
        return Dictionary(uniqueKeysWithValues: MediaCacheKind.allCases.map { kind in
            reconcile(kind, database: db)
            prune(kind, database: db)
            return (kind, (try? db.total(kind)) ?? 0)
        })
    }

    func clear(_ kind: MediaCacheKind) {
        invalidateWrites(kind)
        let db = open()
        for file in (try? FileManager.default.contentsOfDirectory(at: folder(kind), includingPropertiesForKeys: nil)) ?? [] {
            try? FileManager.default.removeItem(at: file)
        }
        try? db?.clear(kind)
    }
}
