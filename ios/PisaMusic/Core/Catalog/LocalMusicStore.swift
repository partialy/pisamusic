import Foundation
import Observation

enum LocalMusicCategory: String, CaseIterable, Identifiable {
    case all = "全部"
    case artists = "歌手"
    case albums = "专辑"
    case folders = "文件夹"
    var id: Self { self }
}

struct LocalMusicGroupKey: Hashable {
    let category: LocalMusicCategory
    let title: String
    let subtitle: String
}

struct LocalMusicGroup: Identifiable {
    let key: LocalMusicGroupKey
    let tracks: [TrackSummary]
    var id: LocalMusicGroupKey { key }
}

extension LibraryCatalog {
    var localTracks: [TrackSummary] {
        var seen = Set<String>()
        return (local.tracks + downloads.tracks).filter { seen.insert($0.id).inserted }
    }
}

/// 应用级真实本地索引；Canvas 和指定预览页继续使用模拟曲库。
@Observable
final class LocalMusicStore {
    private let repository: LocalMusicLibrary?
    private(set) var tracks: [TrackSummary]
    private(set) var cloudTracks: [ThirdPartyProvider: [TrackSummary]]
    private(set) var uploadedTracks: [ThirdPartyProvider: [TrackSummary]] = [:]
    private var folders: [String: String]
    private var groupedTracks: [LocalMusicCategory: [LocalMusicGroup]] = [:]
    @ObservationIgnored private var appliedSnapshot: LocalLibrarySnapshot?
    private(set) var isScanning = false
    private(set) var loaded = false
    private(set) var error: String?
    var isNative: Bool { repository != nil }

    init(library: LibraryCatalog, repository: LocalMusicLibrary? = nil) {
        self.repository = repository
        let initialTracks = repository == nil ? library.localTracks : []
        tracks = initialTracks
        let downloaded = Set(library.downloads.tracks.map(\.id))
        folders = Dictionary(uniqueKeysWithValues: initialTracks.enumerated().map { index, track in
            (track.id, downloaded.contains(track.id) ? "下载/Pisa Music" : (index.isMultiple(of: 2) ? "音乐/本地收藏" : "音乐/无损音乐"))
        })
        cloudTracks = repository == nil ? [.kg: library.cloud.tracks, .wy: Array(initialTracks.prefix(5))] : [:]
        rebuildGroups()
    }

    func restore() async {
        guard !loaded, let repository else { return }
        do { apply(try await repository.load()); loaded = true }
        catch { self.error = "无法读取本地曲库，请重新扫描" }
    }

    func scan() async -> LocalScanResult? {
        guard let repository, !isScanning else { return nil }
        isScanning = true; error = nil
        defer { isScanning = false }
        do {
            let result = try await repository.scan()
            apply(result.snapshot); loaded = true
            return result
        } catch is CancellationError { return nil }
        catch { self.error = "扫描失败，请检查文件后重试"; return nil }
    }

    func importFiles(_ urls: [URL]) async -> LocalScanResult? {
        guard let repository, !isScanning else { return nil }
        isScanning = true; error = nil
        defer { isScanning = false }
        do {
            let result = try await repository.importSources(urls)
            apply(result.snapshot); loaded = true
            return result
        } catch is CancellationError { return nil }
        catch { self.error = "导入失败，请检查文件权限和可用空间"; return nil }
    }

    private func apply(_ snapshot: LocalLibrarySnapshot) {
        guard appliedSnapshot != snapshot else { return }
        appliedSnapshot = snapshot
        tracks = snapshot.records.map { record in
            TrackSummary(id: "local:" + record.id, title: record.title, artist: record.artist, album: record.album,
                         artwork: "DefaultTrackCover", duration: record.duration, qualityLabel: record.media.badge,
                         sourceTag: "L", artworkReference: record.artworkID.map { ArtworkReference(raw: nil, source: "local", localArtworkID: $0) },
                         playable: true, localMedia: record.media)
        }
        folders = Dictionary(uniqueKeysWithValues: snapshot.records.map { record in
            let parent = (record.media.relativePath as NSString).deletingLastPathComponent
            return ("local:" + record.id, parent.isEmpty ? "文件" : parent)
        })
        rebuildGroups()
    }

    func groups(for category: LocalMusicCategory) -> [LocalMusicGroup] { groupedTracks[category] ?? [] }

    private func rebuildGroups() {
        groupedTracks = Dictionary(uniqueKeysWithValues: [LocalMusicCategory.artists, .albums, .folders].map { ($0, buildGroups(for: $0)) })
    }

    private func buildGroups(for category: LocalMusicCategory) -> [LocalMusicGroup] {
        guard category != .all else { return [] }
        let grouped = Dictionary(grouping: tracks) { track in
            switch category {
            case .artists: LocalMusicGroupKey(category: category, title: track.artist, subtitle: "")
            case .albums: LocalMusicGroupKey(category: category, title: track.album, subtitle: track.artist)
            case .folders: folderKey(for: track)
            case .all: LocalMusicGroupKey(category: category, title: "", subtitle: "")
            }
        }
        return grouped.map { LocalMusicGroup(key: $0.key, tracks: $0.value) }.sorted {
            if $0.key.title == $1.key.title { return $0.key.subtitle.localizedStandardCompare($1.key.subtitle) == .orderedAscending }
            return $0.key.title.localizedStandardCompare($1.key.title) == .orderedAscending
        }
    }

    func addLocal(_ songs: [TrackSummary]) {
        guard !isNative else { return }
        var ids = Set(tracks.map(\.id))
        for song in songs where ids.insert(song.id).inserted { tracks.append(song); folders[song.id] = "音乐/导入音乐" }
        rebuildGroups()
    }

    func remove(_ songs: [TrackSummary], provider: ThirdPartyProvider? = nil) {
        let ids = Set(songs.map(\.id))
        if let provider { cloudTracks[provider]?.removeAll { ids.contains($0.id) }; return }
        if let repository {
            let paths = Set(songs.compactMap { $0.localMedia?.relativePath })
            Task {
                do { apply(try await repository.remove(paths: paths)) }
                catch { self.error = "移除失败，请重试" }
            }
        } else {
            tracks.removeAll { ids.contains($0.id) }
            for id in ids { folders.removeValue(forKey: id) }
            rebuildGroups()
        }
    }

    func upload(_ songs: [TrackSummary], to provider: ThirdPartyProvider) {
        guard !isNative else { return }
        var ids = Set(cloudTracks[provider, default: []].map(\.id))
        let added = songs.filter { ids.insert($0.id).inserted }
        cloudTracks[provider, default: []].append(contentsOf: added)
        let uploadedIDs = Set(added.map(\.id))
        uploadedTracks[provider, default: []].removeAll { uploadedIDs.contains($0.id) }
        uploadedTracks[provider, default: []].append(contentsOf: added)
    }

    private func folderKey(for track: TrackSummary) -> LocalMusicGroupKey {
        let path = folders[track.id] ?? "音乐/本地收藏"
        return LocalMusicGroupKey(category: .folders, title: path.split(separator: "/").last.map(String.init) ?? path, subtitle: path)
    }
}
