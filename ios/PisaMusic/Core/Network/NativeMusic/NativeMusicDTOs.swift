import Foundation

// MARK: - 灵活 JSON 标量包装（零递归树开销，兼容上游 Int / Double / String 混用）

nonisolated struct FlexibleStringID: Decodable, Sendable, Hashable {
    let value: String

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if container.decodeNil() {
            value = ""
        } else if let text = try? container.decode(String.self) {
            value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        } else if let integer = try? container.decode(Int64.self) {
            value = String(integer)
        } else if let double = try? container.decode(Double.self), let integer = Int64(exactly: double) {
            value = String(integer)
        } else {
            value = ""
        }
    }

    var positiveInt64: Int64? {
        guard let parsed = Int64(value), parsed > 0 else { return nil }
        return parsed
    }

    var positiveDecimalString: String? {
        positiveInt64.map(String.init)
    }

    var nonEmpty: String? {
        value.isEmpty ? nil : value
    }
}

nonisolated struct FlexibleInt: Decodable, Sendable {
    let value: Int?

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let int = try? container.decode(Int.self) {
            value = int
        } else if let double = try? container.decode(Double.self), let integer = Int(exactly: double) {
            value = integer
        } else if let text = try? container.decode(String.self),
                  let parsed = Int(text.trimmingCharacters(in: .whitespacesAndNewlines)) {
            value = parsed
        } else {
            value = nil
        }
    }
}

nonisolated struct FlexibleDouble: Decodable, Sendable {
    let value: Double

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()
        if let double = try? container.decode(Double.self) {
            value = double.isFinite ? double : 0
        } else if let int = try? container.decode(Int64.self) {
            value = Double(int)
        } else if let text = try? container.decode(String.self),
                  let parsed = Double(text.trimmingCharacters(in: .whitespacesAndNewlines)), parsed.isFinite {
            value = parsed
        } else {
            value = 0
        }
    }
}

// MARK: - 网易云强类型 DTO（直连与网关回退共用）

nonisolated protocol WYEnvelopeChecking: Decodable, Sendable {
    var code: Int { get }
    var message: String? { get }
    var msg: String? { get }
}

nonisolated struct WYResultEnvelope<Value: Decodable & Sendable>: WYEnvelopeChecking {
    let code: Int
    let message: String?
    let msg: String?
    let result: Value?
}

nonisolated struct WYPersonalizedPlaylistDTO: Decodable, Sendable {
    let id: FlexibleStringID?
    let name: String?
    let picUrl: String?
    let trackCount: FlexibleInt?
    let playCount: FlexibleDouble?
}

nonisolated struct WYPersonalizedNewSongDTO: Decodable, Sendable {
    let id: FlexibleStringID?
    let name: String?
    let picUrl: String?
    let song: WYSongDTO?
}

nonisolated struct WYSongDTO: Decodable, Sendable {
    nonisolated struct Artist: Decodable, Sendable {
        let name: String?
    }

    nonisolated struct Album: Decodable, Sendable {
        let name: String?
        let picUrl: String?
    }

    let id: FlexibleStringID?
    let name: String?
    let ar: [Artist]?
    let artists: [Artist]?
    let al: Album?
    let album: Album?
    let dt: FlexibleDouble?
    let duration: FlexibleDouble?
}

nonisolated struct WYPlaylistDetailResponse: WYEnvelopeChecking {
    nonisolated struct TrackID: Decodable, Sendable {
        let id: FlexibleStringID?
    }

    nonisolated struct Playlist: Decodable, Sendable {
        let id: FlexibleStringID?
        let privacy: FlexibleInt?
        let cloudTrackCount: FlexibleInt?
        let trackIds: [TrackID]?
    }

    let code: Int
    let message: String?
    let msg: String?
    let playlist: Playlist?
}

nonisolated struct WYSongListResponse: WYEnvelopeChecking {
    let code: Int
    let message: String?
    let msg: String?
    let songs: [WYSongDTO]?
}

// MARK: - 酷狗强类型 DTO（直连与网关回退共用）

nonisolated struct KGEnvelope<Value: Decodable & Sendable>: Decodable, Sendable {
    let status: FlexibleInt?
    let code: FlexibleInt?
    let errorCode: FlexibleInt?
    let errcode: FlexibleInt?
    let errorMsg: String?
    let error: String?
    let data: Value?

    nonisolated enum CodingKeys: String, CodingKey {
        case status
        case code
        case errorCode = "error_code"
        case errcode
        case errorMsg = "error_msg"
        case error
        case data
    }

    var resolvedErrorCode: Int {
        errorCode?.value ?? errcode?.value ?? code?.value ?? -1
    }

    /// 同时兼容酷狗官方 `{status: 1, error_code: 0}` 与历史代理 `{code: 0}`。
    var isSuccess: Bool {
        if let status, status.value != 1 { return false }
        for field in [code, errorCode, errcode].compactMap({ $0 }) where field.value != 0 { return false }
        return resolvedErrorCode == 0 && data != nil
    }
}

nonisolated struct KGTopPlaylistDataDTO: Decodable, Sendable {
    let specialList: [KGSpecialPlaylistDTO]?

    nonisolated enum CodingKeys: String, CodingKey {
        case specialList = "special_list"
    }
}

nonisolated struct KGSpecialPlaylistDTO: Decodable, Sendable {
    let globalCollectionId: FlexibleStringID?
    let specialname: String?
    let show: String?
    let flexibleCover: String?
    let imgurl: String?
    let pic: String?
    let intro: String?
    let songCount: FlexibleInt?
    let playCount: FlexibleDouble?
    let collectcount: FlexibleDouble?

    nonisolated enum CodingKeys: String, CodingKey {
        case globalCollectionId = "global_collection_id"
        case specialname
        case show
        case flexibleCover = "flexible_cover"
        case imgurl
        case pic
        case intro
        case songCount = "song_count"
        case playCount = "play_count"
        case collectcount
    }
}

nonisolated struct KGRecommendSongsDataDTO: Decodable, Sendable {
    let songList: [KGRecommendSongDTO]?

    nonisolated enum CodingKeys: String, CodingKey {
        case songList = "song_list"
    }
}

nonisolated struct KGTopCardDataDTO: Decodable, Sendable {
    let cardId: FlexibleInt?
    let recDesc: String?
    let songList: [KGRecommendSongDTO]?

    nonisolated enum CodingKeys: String, CodingKey {
        case cardId = "card_id"
        case recDesc = "rec_desc"
        case songList = "song_list"
    }
}

nonisolated struct KGRecommendSongDTO: Decodable, Sendable {
    let hash: String?
    let songname: String?
    let authorName: String?
    let albumName: String?
    let sizableCover: String?
    let timeLength: FlexibleDouble?
    let mixsongid: FlexibleStringID?

    nonisolated enum CodingKeys: String, CodingKey {
        case hash
        case songname
        case authorName = "author_name"
        case albumName = "album_name"
        case sizableCover = "sizable_cover"
        case timeLength = "time_length"
        case mixsongid
    }
}

nonisolated struct KGPlaylistDetailItemDTO: Decodable, Sendable {
    let globalCollectionId: FlexibleStringID?
    let isPri: FlexibleInt?
    let isPublish: FlexibleInt?
    let isDrop: FlexibleInt?

    nonisolated enum CodingKeys: String, CodingKey {
        case globalCollectionId = "global_collection_id"
        case isPri = "is_pri"
        case isPublish = "is_publish"
        case isDrop = "is_drop"
    }

    var isPublic: Bool {
        isPri?.value == 0 && isPublish?.value == 1 && isDrop?.value == 0
    }
}

nonisolated struct KGPlaylistTrackAllDataDTO: Decodable, Sendable {
    let beginIndex: FlexibleInt?
    let count: FlexibleInt?
    let total: FlexibleInt?
    let songs: [KGPlaylistTrackRowDTO]?
    let info: [KGPlaylistTrackRowDTO]?
    let listInfo: KGPlaylistDetailItemDTO?

    nonisolated enum CodingKeys: String, CodingKey {
        case beginIndex = "begin_idx"
        case count
        case total
        case songs
        case info
        case listInfo = "list_info"
    }

    var rows: [KGPlaylistTrackRowDTO]? {
        songs ?? info
    }
}

nonisolated struct KGPlaylistTrackRowDTO: Decodable, Sendable {
    nonisolated struct Singer: Decodable, Sendable {
        let name: String?
    }

    nonisolated struct AlbumInfo: Decodable, Sendable {
        let name: String?
    }

    let hash: String?
    let name: String?
    let albumId: FlexibleStringID?
    let timelen: FlexibleDouble?
    let cover: String?
    let mixsongid: FlexibleStringID?
    let albuminfo: AlbumInfo?
    let singerinfo: [Singer]?

    nonisolated enum CodingKeys: String, CodingKey {
        case hash
        case name
        case albumId = "album_id"
        case timelen
        case cover
        case mixsongid
        case albuminfo
        case singerinfo
    }
}
