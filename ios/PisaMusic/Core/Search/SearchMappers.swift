import Foundation

/// 映射 Android 同款音源 ID、封面及播放扩展字段，统一交给 TrackSummary。
enum SearchMappers {
    static func track(_ input: SearchPayload, source: MusicSearchSource) -> TrackSummary? {
        let platform = source.sourceBadge.source
        switch source {
        case .kugou, .kugouLite:
            return kgTrack(input, platform: platform)
        case .netease:
            let album = input["al"].exists ? input["al"] : input["album"]
            return makeTrack(platform, id: input.string("id"), title: input.string("name"),
                singer: names(input.array("ar", "artists")), album: album.string("name"),
                cover: album.string("picUrl"), duration: (input["dt"].number ?? input["duration"].number ?? 0) / 1000)
        case .qq:
            let row = input["song_info"].exists ? input["song_info"] : (input["song"].exists ? input["song"] : input)
            let album = row["album"]
            guard let mid = row.string("mid"), mid.range(of: "^[A-Za-z0-9]{1,32}$", options: .regularExpression) != nil,
                  mid.contains(where: \.isLetter) else { return nil }
            let albumMid = album.string("mid")
            let singerMid = row["singer"].items?.lazy.compactMap { qqCoverMid($0) }.first
            let cover = qqCoverMid(album).map { "https://y.gtimg.cn/music/photo_new/T002R300x300M000\($0).jpg" }
                ?? singerMid.map { "https://y.gtimg.cn/music/photo_new/T001R300x300M000\($0).jpg" }
            let extra = ["songmid": mid, "song_id": row.string("id"), "media_mid": row["file"].string("media_mid"),
                         "song_type": row.string("type"), "album_mid": albumMid].compactMapValues { $0 }
            return makeTrack(platform, id: mid, title: row.string("name", "title"), singer: names(row["singer"].items, separator: " / "),
                album: album.string("name", "title"), cover: cover, duration: row["interval"].number ?? 0, extra: extra)
        case .kuwo:
            return makeTrack(platform, id: input.string("id"), title: input.string("name"), singer: input.string("artist"),
                album: input.string("album"), cover: input.string("cover"), duration: input["duration"].number ?? 0)
        default:
            let wire = platform == .kw ? "kuwo" : platform.rawValue
            guard input.string("source") == wire else { return nil }
            var extra = input["extra"].strings
            if let albumID = input.string("album_id"), extra["album_id"] == nil { extra["album_id"] = albumID }
            let preferred: String?
            switch platform {
            case .kw: preferred = extra["rid"]
            case .soda, .jamendo: preferred = extra["track_id"]
            case .qianqian: preferred = extra["tsid"]
            case .joox: preferred = extra["songid"]
            default: preferred = nil
            }
            guard let id = preferred ?? input.string("id") else { return nil }
            if platform == .fivesing, id.range(of: "^[1-9][0-9]*\\|[a-z]+$", options: .regularExpression) == nil { return nil }
            if platform == .bilibili, id.range(of: "^BV[A-Za-z0-9]{10}\\|[1-9][0-9]*$", options: .regularExpression) == nil { return nil }
            var track = makeTrack(platform, id: id, title: input.string("name"), singer: input.string("artist"), album: input.string("album"),
                cover: input.string("cover"), duration: input["duration"].number ?? 0, extra: extra)
            if source == .kuwoMusicService { track?.sourceTag = "WN" }
            return track
        }
    }

    private static func kgTrack(_ row: SearchPayload, platform: MusicSource) -> TrackSummary? {
        let info = row["audio_info"].exists ? row["audio_info"] : row
        let base = row["base"].exists ? row["base"] : row
        let id = info.string("FileHash", "hash") ?? (platform == .kg ? row.string("SQFileHash", "HQFileHash") : nil)
        guard let id, NativeMusicCrypto.isHex32(id) else { return nil }
        let authors = row["authors"].items?.compactMap { $0["base"].string("author_name") ?? $0.string("author_name") }.joined(separator: "、")
        let singer = base.string("SingerName", "author_name") ?? authors ?? names(row.array("Singers", "singerinfo"))
        let raw = base.string("SongName", "OriSongName", "audio_name", "songname", "song_name", "name", "filename", "FileName")
        var title = raw ?? ""
        if !singer.isEmpty, title.hasPrefix(singer + " - ") { title = String(title.dropFirst(singer.count + 3)) }
        if let suffix = row.string("songname_suffix") { title += suffix }
        let album = row["album_info"].exists ? row["album_info"] : row["albuminfo"]
        let cover = row.string("Image", "AlbumImage", "cover", "sizable_cover") ?? album.string("cover")
        let duration = row["Duration"].number ?? (info["timelength"].number ?? info["timelen"].number ?? info["duration"].number ?? 0) / 1000
        let extra = ["album_id": row.string("AlbumID", "album_id"), "album_audio_id": row.string("MixSongID", "mixsongid")].compactMapValues { $0 }
        return makeTrack(platform, id: id, title: title, singer: singer, album: row.string("AlbumName", "album_name") ?? album.string("name", "album_name"),
            cover: cover, duration: duration, extra: extra, urlParam: platform == .kg ? row.string("MixSongID", "mixsongid") : nil)
    }

    static func collection(_ row: SearchPayload, source: MusicSearchSource, artist: Bool) -> MusicCollectionSummary? {
        let platform = source.sourceBadge.source
        let id: String?
        let title: String?
        let cover: String?
        let count: Int
        var plays: Int?
        if artist {
            switch platform {
            case .kg:
                id = row.string("AuthorId", "author_id"); title = row.string("AuthorName", "author_name")
                cover = row.string("Avatar", "sizable_avatar"); count = row.count("AudioCount", "song_count") ?? 0
            case .wy:
                id = row.string("id"); title = row.string("name"); cover = row.string("avatar", "img1v1Url", "picUrl", "cover")
                count = row.count("musicSize") ?? 0
            case .qq:
                id = row.string("mid", "singerMID", "singerMid")
                title = row.string("name", "singerName", "title")
                cover = row.string("pic", "singer_pic", "singerPic") ?? id.map { "https://y.gtimg.cn/music/photo_new/T001R300x300M000\($0).jpg" }
                count = row.count("song_num", "songNum") ?? 0
            default: return nil
            }
        } else {
            switch platform {
            case .kg:
                id = row.string("gid") ?? row.string("specialid").map { "collection_\($0)" }
                title = row.string("specialname"); cover = row.string("img"); count = row.count("song_count") ?? 0
                plays = row.count("total_play_count", "play_count")
            case .wy:
                id = row.string("id"); title = row.string("name"); cover = row.string("coverImgUrl", "picUrl")
                count = row.count("trackCount") ?? 0; plays = row.count("playCount")
            case .qq:
                id = row.string("id", "dissid", "diss_id", "tid")
                title = row.string("title", "dissname", "name", "dirName")
                cover = row["cover"].string("default_url") ?? row.string("picurl", "logo", "imgurl", "picUrl", "cover")
                count = row.count("songnum", "songNum", "song_cnt", "song_count", "song_num") ?? 0
                plays = row.count("listennum", "playCnt", "play_cnt", "play_count")
            default:
                guard row.string("source") == (platform == .kw ? "kuwo" : platform.rawValue) else { return nil }
                id = row.string("id"); title = row.string("name"); cover = row.string("cover")
                count = row.count("track_count") ?? 0; plays = row.count("play_count")
            }
        }
        guard let id, validCollectionID(id, source: platform, artist: artist), let title = clean(title) else { return nil }
        let artwork = ArtworkReference(raw: cover, source: platform.rawValue)
        let reference = SearchCollectionKey(source: platform, id: id, artist: artist).reference
        return .init(reference: reference, title: title, subtitle: artist ? "歌手 · \(count) 首歌曲" : "\(count) 首歌曲", artwork: "DefaultPlaylistCover",
            trackCount: count, playCount: plays, remoteArtworkURL: artwork.candidates(size: 480).first, artworkReference: artwork)
    }

    static func validCollectionID(_ id: String, source: MusicSource, artist: Bool) -> Bool {
        guard id != "0" else { return false }
        if source == .wy || (source == .qq && !artist) {
            return id.count <= 19 && NativeMusicCrypto.isASCIIUnsignedInt(id)
        }
        if source == .qq && artist {
            return id.count <= 32 && id.utf8.allSatisfy { (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) }
        }
        if source == .kg || source == .kgLite {
            return NativeMusicCrypto.isValidKGCollectionID(id)
        }
        return id.range(of: "^[A-Za-z0-9_:.|\\-]{1,191}$", options: .regularExpression) != nil
    }

    private static func makeTrack(_ source: MusicSource, id: String?, title: String?, singer: String?, album: String?, cover: String?, duration: Double,
                                  extra: [String: String]? = nil, urlParam: String? = nil) -> TrackSummary? {
        let pattern = source == .joox ? "^[A-Za-z0-9_+/\\-]{1,189}={0,2}$" : "^[A-Za-z0-9_:.|\\-]{1,191}$"
        guard let id, id != "0", id.range(of: pattern, options: .regularExpression) != nil, let title = clean(title) else { return nil }
        return .catalogTrack(source: source.rawValue, id: id, name: title, singer: clean(singer) ?? "", album: clean(album) ?? "",
            cover: cover, duration: duration, urlParam: urlParam, extra: extra)
    }

    private static func names(_ values: [SearchPayload]?, separator: String = "、") -> String {
        (values ?? []).compactMap { clean($0.string("name")) }.joined(separator: separator)
    }

    private static func qqCoverMid(_ row: SearchPayload) -> String? {
        [row.string("mid"), row.string("pmid")?.split(separator: "_").first.map(String.init)].compactMap { $0 }
            .first { $0.range(of: "^[A-Za-z0-9]{1,32}$", options: .regularExpression) != nil }
    }

    private static func clean(_ value: String?) -> String? {
        guard let value else { return nil }
        let result = value.replacingOccurrences(of: "</?em[^>]*>", with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return result.isEmpty ? nil : result
    }
}
