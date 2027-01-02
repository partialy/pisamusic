import Foundation

/// 酷狗 / 网易云匿名公开接口直连客户端。
/// 标记为 `nonisolated final class: Sendable`，加密、网络传输和强类型 JSON 解码全部运行在后台协作线程池。
/// 仅访问白名单 HTTPS 官方域名，不携带任何账号凭据或系统 Token，也不自动跟随重定向。
nonisolated final class NativeMusicClient: Sendable {
    private static let maxResponseBytes = 8 * 1024 * 1024
    private static let deviceIDKey = "pisa.native_music.device_id.v1"
    private static let topCardFakem = "60f7ebf1f812edbac3c63a7310001701760f"
    private static let topCardUserInfo = "a0c35cd40af564444b5584c2754dedec"

    private let transport: APITransport
    private let deviceID: String
    private let mid: String

    init(transport: APITransport = APITransport(), defaults: UserDefaults = .standard) {
        self.transport = transport
        if let saved = defaults.string(forKey: Self.deviceIDKey),
           NativeMusicCrypto.isHex32(saved, lowercaseOnly: true) {
            self.deviceID = saved
        } else {
            let generated = (try? NativeMusicCrypto.randomString(length: 32, alphabet: "0123456789abcdef"))
                ?? NativeMusicCrypto.md5Hex(UUID().uuidString)
            defaults.set(generated, forKey: Self.deviceIDKey)
            self.deviceID = generated
        }
        self.mid = NativeMusicCrypto.kgMid(guid: self.deviceID)
    }

    // MARK: - 网易云官方直连

    func wyRecommendedPlaylists(limit: Int = 18) async throws -> [WYPersonalizedPlaylistDTO] {
        let envelope: WYResultEnvelope<[WYPersonalizedPlaylistDTO]> = try await wy(
            uri: "/api/personalized/playlist",
            data: ["limit": max(1, min(limit, 100)), "total": true, "n": 1000],
            weapi: true
        )
        guard let result = envelope.result else { throw APIError.invalidResponse }
        return result
    }

    func wyRecommendedNewSongs(limit: Int = 18) async throws -> [WYPersonalizedNewSongDTO] {
        let envelope: WYResultEnvelope<[WYPersonalizedNewSongDTO]> = try await wy(
            uri: "/api/personalized/newsong",
            data: ["type": "recommend", "limit": max(1, min(limit, 100)), "areaId": 0],
            weapi: true
        )
        guard let result = envelope.result else { throw APIError.invalidResponse }
        return result
    }

    func wyPlaylistDetail(id: String) async throws -> [Int64] {
        guard NativeMusicCrypto.isASCIIUnsignedInt(id) else {
            throw APIError.invalidRequest
        }
        let response: WYPlaylistDetailResponse = try await wy(
            uri: "/api/v6/playlist/detail",
            data: ["id": id, "n": 100_000, "s": 0],
            weapi: false
        )
        guard let playlist = response.playlist,
              playlist.id?.value == id,
              playlist.privacy?.value == 0,
              playlist.cloudTrackCount?.value == 0,
              let trackIDs = playlist.trackIds else {
            throw APIError.invalidResponse
        }
        let ids = trackIDs.compactMap { $0.id?.positiveInt64 }
        guard ids.count == trackIDs.count, ids.count <= 100_000 else { throw APIError.invalidResponse }
        return ids
    }

    func wySongDetails(ids: [Int64]) async throws -> [WYSongDTO] {
        guard !ids.isEmpty else { throw APIError.invalidRequest }
        let entries = ids.map { ["id": $0] }
        let encodedIDs = try NativeMusicCrypto.compactJSONString(entries)
        let response: WYSongListResponse = try await wy(
            uri: "/api/v3/song/detail",
            data: ["c": encodedIDs],
            weapi: true
        )
        guard let songs = response.songs else { throw APIError.invalidResponse }
        return songs
    }

    // MARK: - 酷狗官方直连

    func kgRecommendedPlaylists(categoryID: Int = 0, page: Int = 1, pageSize: Int = 30) async throws -> [KGSpecialPlaylistDTO] {
        let nowSec = String(Int64(Date().timeIntervalSince1970))
        let body: [String: Any] = [
            "appid": 1005,
            "mid": mid,
            "clientver": 20489,
            "platform": "android",
            "clienttime": nowSec,
            "userid": 0,
            "module_id": 1,
            "page": max(1, page),
            "pagesize": max(1, min(pageSize, 100)),
            "key": NativeMusicCrypto.kgParamsKey(nowSec),
            "special_recommend": [
                "withtag": 1,
                "withsong": 1,
                "sort": 1,
                "ugc": 1,
                "is_selected": 0,
                "withrecommend": 1,
                "area_code": 1,
                "categoryid": categoryID,
            ],
            "req_multi": 1,
            "retrun_min": 5,
            "return_special_falg": 1,
        ]
        let data: KGTopPlaylistDataDTO = try await kg(
            path: "/v2/special_recommend",
            route: "specialrec.service.kugou.com",
            bodyObject: body
        )
        guard let list = data.specialList else { throw APIError.invalidResponse }
        return list
    }

    func kgTopCard(cardID: Int) async throws -> KGTopCardDataDTO {
        guard (3...5).contains(cardID) else { throw APIError.invalidRequest }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let body: [String: Any] = [
            "appid": 1005,
            "clientver": 20489,
            "platform": "android",
            "clienttime": nowMs,
            "userid": 0,
            "key": NativeMusicCrypto.kgParamsKey(String(nowMs)),
            "fakem": Self.topCardFakem,
            "area_code": 1,
            "mid": mid,
            "uuid": "-",
            "client_playlist": [String](),
            "u_info": Self.topCardUserInfo,
        ]
        let data: KGTopCardDataDTO = try await kg(
            path: "/singlecardrec.service/v1/single_card_recommend",
            params: [
                "card_id": String(cardID),
                "fakem": Self.topCardFakem,
                "area_code": "1",
                "platform": "ios",
            ],
            bodyObject: body
        )
        guard data.cardId?.value == cardID, data.songList != nil else {
            throw APIError.invalidResponse
        }
        return data
    }

    func kgPlaylistDetail(id: String) async throws -> KGPlaylistDetailItemDTO {
        guard NativeMusicCrypto.isValidKGCollectionID(id) else {
            throw APIError.invalidRequest
        }
        let body: [String: Any] = [
            "data": [["global_collection_id": id]],
            "userid": 0,
            "token": "",
        ]
        let items: [KGPlaylistDetailItemDTO] = try await kg(
            path: "/v3/get_list_info",
            route: "pubsongs.kugou.com",
            bodyObject: body
        )
        guard items.count == 1, let info = items.first,
              info.globalCollectionId?.value == id,
              info.isPublic else {
            throw APIError.invalidResponse
        }
        return info
    }

    func kgPlaylistTracks(id: String, offset: Int, pageSize: Int, verifyPublic: Bool) async throws -> KGPlaylistTrackAllDataDTO {
        guard NativeMusicCrypto.isValidKGCollectionID(id), offset >= 0, (1...200).contains(pageSize) else {
            throw APIError.invalidRequest
        }
        if verifyPublic {
            _ = try await kgPlaylistDetail(id: id)
        }
        let data: KGPlaylistTrackAllDataDTO = try await kg(
            path: "/pubsongs/v2/get_other_list_file_nofilt",
            params: [
                "area_code": "1",
                "begin_idx": String(offset),
                "plat": "1",
                "type": "1",
                "mode": "1",
                "personal_switch": "1",
                "pagesize": String(pageSize),
                "global_collection_id": id,
            ]
        )
        guard data.beginIndex?.value == offset, let rows = data.rows, rows.count <= pageSize else {
            throw APIError.invalidResponse
        }
        if let info = data.listInfo, let returnedID = info.globalCollectionId?.nonEmpty,
           returnedID != id || !info.isPublic {
            throw APIError.invalidResponse
        }
        return data
    }

    // MARK: - 协议传输内核

    private func kg<Value: Decodable & Sendable>(
        path: String,
        params: [String: String] = [:],
        host: String = "gateway.kugou.com",
        route: String? = nil,
        bodyObject: Any? = nil,
        kgTid: Int? = nil
    ) async throws -> Value {
        guard host == "kugou.com" || host.hasSuffix(".kugou.com"), path.hasPrefix("/") else {
            throw APIError.invalidRequest
        }
        let nowSec = String(Int64(Date().timeIntervalSince1970))
        var queryParams: [String: String] = [
            "dfid": "-",
            "mid": mid,
            "uuid": "-",
            "appid": NativeMusicCrypto.kgAppID,
            "clientver": NativeMusicCrypto.kgClientVer,
            "clienttime": nowSec,
        ]
        for (key, value) in params {
            queryParams[key] = value
        }
        let bodyData = try bodyObject.map { try NativeMusicCrypto.compactJSONData($0) }
        queryParams["signature"] = NativeMusicCrypto.kgSignAndroid(params: queryParams, body: bodyData ?? Data())

        var components = URLComponents()
        components.scheme = "https"
        components.host = host
        components.path = path
        components.queryItems = queryParams
            .sorted { $0.key < $1.key }
            .map { URLQueryItem(name: $0.key, value: $0.value) }
        guard let url = components.url, isAllowedHost(url, domain: "kugou.com") else {
            throw APIError.invalidRequest
        }

        var request = URLRequest(url: url)
        request.httpMethod = bodyData == nil ? HTTPMethod.get.rawValue : HTTPMethod.post.rawValue
        request.httpBody = bodyData
        request.setValue("PisaMusic", forHTTPHeaderField: "User-Agent")
        request.setValue("1", forHTTPHeaderField: "kg-rc")
        request.setValue("-", forHTTPHeaderField: "dfid")
        request.setValue(mid, forHTTPHeaderField: "mid")
        request.setValue(queryParams["clienttime"] ?? nowSec, forHTTPHeaderField: "clienttime")
        if let route {
            request.setValue(route, forHTTPHeaderField: "x-router")
        }
        if let kgTid {
            request.setValue(String(kgTid), forHTTPHeaderField: "KG-TID")
        }
        if bodyData != nil {
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        }

        let (data, response) = try await transport.send(request)
        guard (200...299).contains(response.statusCode),
              response.value(forHTTPHeaderField: "ssa-code") == nil,
              data.count <= Self.maxResponseBytes,
              let envelope = try? JSONDecoder().decode(KGEnvelope<Value>.self, from: data) else {
            throw APIError.invalidResponse
        }
        guard envelope.status?.value == 1, envelope.isSuccess, let value = envelope.data else {
            throw APIError.server(
                status: response.statusCode,
                code: envelope.resolvedErrorCode,
                key: nil,
                message: envelope.errorMsg ?? envelope.error ?? "",
                retryAfter: nil
            )
        }
        return value
    }

    private func wy<Value: WYEnvelopeChecking>(
        uri: String,
        data: [String: Any],
        weapi: Bool = false
    ) async throws -> Value {
        guard uri.hasPrefix("/api/") else { throw APIError.invalidRequest }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let header: [String: String] = [
            "osver": "Microsoft-Windows-10-Professional-build-19045-64bit",
            "deviceId": deviceID,
            "os": "pc",
            "appver": "3.1.17.204416",
            "versioncode": "140",
            "buildver": String(nowMs / 1000),
            "resolution": "1920x1080",
            "__csrf": "",
            "channel": "netease",
            "requestId": "\(nowMs)_0001",
        ]
        var payloadObject = data
        payloadObject["e_r"] = false
        if weapi {
            payloadObject["csrf_token"] = ""
        } else {
            payloadObject["header"] = header
        }
        let json = try NativeMusicCrypto.compactJSONString(payloadObject)
        let formFields = weapi
            ? try NativeMusicCrypto.wyWeapi(json: json)
            : try NativeMusicCrypto.wyEapi(uri: uri, json: json)
        let cookiePairs = weapi ? ["__csrf": ""] : header
        let cookieHeader = cookiePairs
            .sorted { $0.key < $1.key }
            .map { "\(NativeMusicCrypto.percentEncodeRFC3986($0.key))=\(NativeMusicCrypto.percentEncodeRFC3986($0.value))" }
            .joined(separator: "; ")

        let suffix = String(uri.dropFirst("/api/".count))
        let host = weapi ? "music.163.com" : "interfacepc.music.163.com"
        let prefix = weapi ? "/weapi/" : "/eapi/"
        guard let url = URL(string: "https://\(host)\(prefix)\(suffix)"),
              url.scheme == "https",
              url.host == host else {
            throw APIError.invalidRequest
        }

        var request = URLRequest(url: url)
        request.httpMethod = HTTPMethod.post.rawValue
        request.httpBody = NativeMusicCrypto.formEncoded(formFields)
        request.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
        request.setValue("https://music.163.com/", forHTTPHeaderField: "Referer")
        request.setValue("Mozilla/5.0", forHTTPHeaderField: "User-Agent")
        request.setValue(cookieHeader, forHTTPHeaderField: "Cookie")

        let (raw, response) = try await transport.send(request)
        guard (200...299).contains(response.statusCode),
              raw.count <= Self.maxResponseBytes,
              let envelope = try? JSONDecoder().decode(Value.self, from: raw) else {
            throw APIError.invalidResponse
        }
        guard envelope.code == 200 else {
            throw APIError.server(
                status: response.statusCode,
                code: envelope.code,
                key: nil,
                message: envelope.message ?? envelope.msg ?? "",
                retryAfter: nil
            )
        }
        return envelope
    }

    private func isAllowedHost(_ url: URL, domain: String) -> Bool {
        guard url.scheme == "https",
              url.user == nil,
              url.password == nil,
              url.fragment == nil,
              let host = url.host?.lowercased() else {
            return false
        }
        return host == domain || host.hasSuffix("." + domain)
    }
}
