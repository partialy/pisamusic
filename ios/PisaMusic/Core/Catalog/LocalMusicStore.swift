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

/// 窗口内模拟本地索引和私人云盘，统一供各级页面读取。
@Observable
final class LocalMusicStore {
    private(set) var tracks: [TrackSummary]
    private(set) var cloudTracks: [ThirdPartyProvider: [TrackSummary]]
    private(set) var uploadedTracks: [ThirdPartyProvider: [TrackSummary]] = [:]
    private var folders: [String: String]

    init(library: LibraryCatalog) {
        let initialTracks = library.localTracks
        tracks = initialTracks
        let downloaded = Set(library.downloads.tracks.map(\.id))
        folders = Dictionary(uniqueKeysWithValues: initialTracks.enumerated().map { index, track in
            (track.id, downloaded.contains(track.id) ? "下载/Pisa Music" : (index.isMultiple(of: 2) ? "音乐/本地收藏" : "音乐/无损音乐"))
        })
        cloudTracks = [.kg: library.cloud.tracks, .wy: Array(initialTracks.prefix(5))]
    }

    func groups(for category: LocalMusicCategory) -> [LocalMusicGroup] {
        guard category != .all else { return [] }
        let grouped = Dictionary(grouping: tracks) { track in
            switch category {
            case .artists:
                LocalMusicGroupKey(category: category, title: track.artist, subtitle: "")
            case .albums:
                LocalMusicGroupKey(category: category, title: track.album, subtitle: track.artist)
            case .folders:
                folderKey(for: track)
            case .all:
                LocalMusicGroupKey(category: category, title: "", subtitle: "")
            }
        }
        return grouped.map { LocalMusicGroup(key: $0.key, tracks: $0.value) }
            .sorted {
                if $0.key.title == $1.key.title {
                    return $0.key.subtitle.localizedStandardCompare($1.key.subtitle) == .orderedAscending
                }
                return $0.key.title.localizedStandardCompare($1.key.title) == .orderedAscending
            }
    }

    func addLocal(_ songs: [TrackSummary]) {
        var ids = Set(tracks.map(\.id))
        for song in songs where ids.insert(song.id).inserted {
            tracks.append(song)
            folders[song.id] = "音乐/导入音乐"
        }
    }

    func remove(_ songs: [TrackSummary], provider: ThirdPartyProvider? = nil) {
        let ids = Set(songs.map(\.id))
        if let provider {
            cloudTracks[provider]?.removeAll { ids.contains($0.id) }
        } else {
            tracks.removeAll { ids.contains($0.id) }
            for id in ids { folders.removeValue(forKey: id) }
        }
    }

    func upload(_ songs: [TrackSummary], to provider: ThirdPartyProvider) {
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
