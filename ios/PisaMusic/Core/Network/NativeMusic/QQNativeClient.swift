import Foundation
import CryptoKit

nonisolated struct QQSearchListPage: Sendable {
    let rows: [APIJSONValue]
    let total: Int?
    let hasMore: Bool
}

/// QQ 音乐官方 `musicu.fcg` 匿名直连客户端。
/// 全程在 actor 后台隔离运行，QIMEI 与 Android Session 单飞初始化并按 24h TTL 持久化。
actor QQNativeClient {
    private static let unsignedCGI = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private static let qimeiURL = "https://api.tencentmusic.com/tme/trpc/proxy"
    private static let androidUA = "QQMusic 20090008(android 15)"
    private static let webUA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private static let maxResponseBytes = 8 * 1024 * 1024

    private static let qimeiRSAPublicKeySPKI =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDEIxgwoutfwoJxcGQeedgP7FG9" +
        "qaIuS0qzfR8gWkrkTZKM2iWHn2ajQpBRZjMSoSf6+KJGvar2ORhBfpDXyVtZ" +
        "CKpqLQ+FLkpncClKVIrBwv6PHyUvuCb0rIarmgDnzkfQAqVufEtR64iazGDK" +
        "atvJ9y6B9NMbHddGSAUmRTCrHQIDAQAB"
    private static let deviceTokenKey = Data("lvcwmSYVr2Axv1gn".utf8)
    private static let deviceTokenIV = Data("Zs0ntDqG2jyhKN0c".utf8)
    private static let qimeiAppKey = "0AND0HD6FE4HY80F"
    private static let qimeiSecret = "ZdJqM15EeO2zWc08"
    private static let qimeiExtra = #"{"appKey":"0AND0HD6FE4HY80F"}"#
    private static let qimeiSignKey = "qimei_qq_androidpzAuCmaFAaFaHrdakPjLIEqKrGnSOOvH"
    private static let hexAlphabet = "0123456789abcdef"

    private nonisolated(unsafe) static let qimeiRSAPublicKey: SecKey? = NativeMusicCrypto.makeRSAPublicKey(spkiBase64: qimeiRSAPublicKeySPKI)

    private enum Platform: Sendable {
        case web
        case android
    }

    private let transport: APITransport
    private let defaults: UserDefaults
    private let jsonDecoder = JSONDecoder()
    private let utcTimestampFormatter: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "UTC")
        formatter.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return formatter
    }()
    private var record: QQDeviceSessionRecord
    private var qimeiTask: Task<String, Error>?
    private var sessionTask: Task<(uid: String, sid: String), Error>?

    init(transport: APITransport = APITransport(), defaults: UserDefaults = .standard) {
        self.transport = transport
        self.defaults = defaults
        if let saved = PreferenceStore.readQQDeviceSession(defaults: defaults),
           NativeMusicCrypto.isHex(saved.guid, length: 32, lowercaseOnly: true),
           NativeMusicCrypto.isHex(saved.guid2, length: 32, lowercaseOnly: true),
           NativeMusicCrypto.isHex(saved.androidID, length: 16, lowercaseOnly: true) {
            self.record = saved
        } else {
            let fresh = QQDeviceSessionRecord(
                guid: Self.randomHex(32),
                guid2: Self.randomHex(32),
                androidID: Self.randomHex(16)
            )
            PreferenceStore.writeQQDeviceSession(fresh, defaults: defaults)
            self.record = fresh
        }
    }

    // MARK: - 公开搜索与详情方法

    func searchSongs(keyword: String, page: Int, limit: Int) async throws -> QQSearchListPage {
        try await search(keyword: keyword, searchType: 0, rowKey: "item_song", page: page, limit: limit)
    }

    func searchPlaylists(keyword: String, page: Int, limit: Int) async throws -> QQSearchListPage {
        try await search(keyword: keyword, searchType: 3, rowKey: "item_songlist", page: page, limit: limit)
    }

    func searchArtists(keyword: String, page: Int, limit: Int) async throws -> QQSearchListPage {
        try await search(keyword: keyword, searchType: 1, rowKey: "singer", page: page, limit: limit)
    }

    func playlistTracks(id: String, page: Int, limit: Int) async throws -> QQSearchListPage {
        guard NativeMusicCrypto.isASCIIUnsignedInt(id), let numeric = Int64(id), numeric > 0,
              (1...200).contains(page), (1...100).contains(limit) else {
            throw APIError.invalidRequest
        }
        let offset = (page - 1) * limit
        let data = try await call(
            module: "music.srfDissInfo.DissInfo",
            method: "CgiGetDiss",
            param: [
                "disstid": numeric,
                "dirid": 0,
                "tag": true,
                "song_begin": offset,
                "song_num": limit,
                "userinfo": true,
                "orderlist": true,
                "onlysonglist": false,
            ],
            platform: .web
        )
        guard data["dirinfo"]["id"].text == id,
              let rows = data["songlist"].items,
              let total = data["total_song_num"].integer, total >= 0,
              rows.count <= limit else {
            throw APIError.invalidResponse
        }
        let hasMore = data["hasmore"].integer.map { $0 == 1 } ?? (offset + rows.count < total)
        return QQSearchListPage(rows: rows, total: total, hasMore: hasMore && !rows.isEmpty)
    }

    func artistSongs(singerMid: String, page: Int, limit: Int) async throws -> QQSearchListPage {
        guard !singerMid.isEmpty, singerMid.count <= 32,
              singerMid.utf8.allSatisfy({ (48...57).contains($0) || (65...90).contains($0) || (97...122).contains($0) }),
              (1...100_000).contains(page), (1...100).contains(limit) else {
            throw APIError.invalidRequest
        }
        let data = try await call(
            module: "music.UnifiedHomepage.UnifiedHomepageSrv",
            method: "GetHomepageTabDetail",
            param: [
                "SingerMid": singerMid,
                "IsQueryTabDetail": 1,
                "TabID": "song_sing",
                "PageNum": page - 1,
                "PageSize": limit,
                "Order": 1,
            ],
            platform: .android
        )
        guard data["TabID"].text == "song_sing",
              let rawList = data["SongTab"]["List"].items,
              rawList.count <= limit else {
            throw APIError.invalidResponse
        }
        let rows = rawList.map { item in
            item["songInfo"].exists ? item["songInfo"] : item
        }
        let hasMore = data["HasMore"].integer.map { $0 == 1 } ?? (rows.count >= limit)
        return QQSearchListPage(rows: rows, total: nil, hasMore: hasMore && !rows.isEmpty)
    }

    private func search(keyword: String, searchType: Int, rowKey: String, page: Int, limit: Int) async throws -> QQSearchListPage {
        let data = try await call(
            module: "music.search.SearchCgiService",
            method: "DoSearchForQQMusicMobile",
            param: [
                "searchid": Self.searchID(),
                "query": keyword,
                "search_type": searchType,
                "num_per_page": limit,
                "page_num": max(1, page),
                "highlight": 0,
                "grp": 1,
                "selectors": [String: String](),
                "vec_selectors": [String](),
            ],
            platform: .android
        )
        let meta = data["meta"]
        let total = meta["sum"].integer
        let body = data["body"]
        let rows: [APIJSONValue]
        if let list = body[rowKey].items {
            rows = list
        } else if total == 0 {
            rows = []
        } else {
            throw APIError.invalidResponse
        }
        let nextPage = meta["nextpage"].integer ?? -1
        let hasMore: Bool
        if nextPage > page {
            hasMore = true
        } else if let total, total > 0 {
            hasMore = (page - 1) * limit + rows.count < total
        } else {
            hasMore = rows.count >= limit
        }
        return QQSearchListPage(rows: rows, total: total, hasMore: hasMore && !rows.isEmpty)
    }

    // MARK: - 协议内核与单飞会话初始化

    private func call(
        module: String,
        method: String,
        param: [String: Any],
        platform: Platform
    ) async throws -> APIJSONValue {
        let comm: [String: Any]
        let ua: String
        switch platform {
        case .web:
            comm = Self.buildWebComm()
            ua = Self.webUA
        case .android:
            comm = try await buildAndroidComm()
            ua = Self.androidUA
        }
        let envelope: [String: Any] = [
            "comm": comm,
            "req_0": [
                "module": module,
                "method": method,
                "param": param,
            ],
        ]
        let body = try NativeMusicCrypto.compactJSONData(envelope)
        let root = try await postJSON(urlString: Self.unsignedCGI, body: body, headers: ["User-Agent": ua])
        let topCode = root["code"].integer ?? -1
        guard topCode == 0 else {
            throw Self.mapCodeError(code: topCode)
        }
        let sub = root["req_0"]
        guard sub.exists else { throw APIError.invalidResponse }
        let subCode = sub["code"].integer ?? -1
        guard subCode == 0 else {
            throw Self.mapCodeError(code: subCode)
        }
        return sub["data"].exists ? sub["data"] : .object([:])
    }

    private func buildAndroidComm() async throws -> [String: Any] {
        let q36 = try await ensureQimei()
        let session = try await ensureSession(q36: q36)
        let ts = Int64(Date().timeIntervalSince1970)
        return [
            "ct": "11",
            "cv": "20090008",
            "v": "20090008",
            "chid": "10003505",
            "tmeAppID": "qqmusic",
            "QIMEI36": q36,
            "traceid": "10002_\(record.guid)_\(ts)",
            "OpenUDID": record.guid,
            "udid": record.guid,
            "OpenUDID2": record.guid2,
            "aid": record.androidID,
            "uid": session.uid,
            "sid": session.sid,
            "os_ver": "15",
            "phonetype": "V2408A",
        ]
    }

    private func ensureQimei() async throws -> String {
        let nowSec = Int64(Date().timeIntervalSince1970)
        if let valid = record.validQimei(nowSec: nowSec) {
            return valid.q36
        }
        if let existing = qimeiTask {
            return try await existing.value
        }
        let snapshot = record
        let task = Task<String, Error> { [self] in
            let ts = Int64(Date().timeIntervalSince1970)
            let cryptKey = Self.randomHex(16)
            let nonce = Self.randomHex(16)
            let digestHex = NativeMusicCrypto.md5Hex(snapshot.androidID)
            let ip = Self.syntheticLocalIP(fromMD5Hex: digestHex)
            let uptimes = utcTimestampFormatter.string(from: Date(timeIntervalSince1970: TimeInterval(ts - 3600)))

            let reservedObject: [String: String] = [
                "harmony": "0",
                "clone": "0",
                "containe": "",
                "oz": try Self.calcDeviceToken(snapshot.androidID),
                "oo": try Self.calcDeviceToken("V2408A"),
                "kelong": "0",
                "ip": ip,
                "uptimes": uptimes,
                "multiUser": "0",
                "bod": "sun",
                "brd": "vivo",
                "dv": "PD2408",
                "firstLevel": "35",
                "manufact": "vivo",
                "name": "PD2408",
                "host": "build",
                "kernel": "Linux 6.6",
                "pre": "0",
                "av": "20.9.0.8",
                "ch": "",
            ]
            let reservedJSON = try NativeMusicCrypto.compactJSONString(reservedObject)
            let payloadObject: [String: Any] = [
                "androidId": snapshot.androidID,
                "platformId": 1,
                "appKey": Self.qimeiAppKey,
                "appVersion": "20.9.0.8",
                "beaconIdSrc": "k1:2026-12-01123456.123456789;k3:0000000000000000;k4:\(snapshot.androidID);",
                "brand": "vivo",
                "channelId": "10003505",
                "cid": "",
                "imei": "419345377157700",
                "imsi": "",
                "mac": "",
                "model": "V2408A",
                "networkType": "wifi",
                "oaid": "",
                "osVersion": "Android 15,level 35",
                "qimei": "",
                "qimei36": "",
                "sdkVersion": "1.2.13.6",
                "targetSdkVersion": "30",
                "audit": "",
                "userId": "{}",
                "packageId": "com.tencent.qqmusic",
                "deviceType": "Phone",
                "sdkName": "",
                "reserved": reservedJSON,
            ]
            let payloadJSON = try NativeMusicCrypto.compactJSONString(payloadObject)
            guard let rsaKey = Self.qimeiRSAPublicKey else { throw APIError.encryption }
            let keyBytes = Data(cryptKey.utf8)
            let keyEnc = try NativeMusicCrypto.rsaEncryptPKCS1(keyBytes, key: rsaKey).base64EncodedString()
            let paramsEnc = try NativeMusicCrypto.aes128CBC(Data(payloadJSON.utf8), key: keyBytes, iv: keyBytes).base64EncodedString()
            let sign = NativeMusicCrypto.md5Hex(
                keyEnc + paramsEnc + String(ts * 1000) + nonce + Self.qimeiSecret + Self.qimeiExtra
            )
            let reqBody: [String: Any] = [
                "app": 0,
                "os": 1,
                "qimeiParams": [
                    "key": keyEnc,
                    "params": paramsEnc,
                    "time": String(ts),
                    "nonce": nonce,
                    "sign": sign,
                    "extra": Self.qimeiExtra,
                ],
            ]
            let bodyData = try NativeMusicCrypto.compactJSONData(reqBody)
            let resp = try await postJSON(
                urlString: Self.qimeiURL,
                body: bodyData,
                headers: [
                    "method": "GetQimei",
                    "service": "trpc.tme_datasvr.qimeiproxy.QimeiProxy",
                    "appid": "qimei_qq_android",
                    "sign": NativeMusicCrypto.md5Hex(Self.qimeiSignKey + String(ts)),
                    "User-Agent": "QQMusic",
                    "timestamp": String(ts),
                ]
            )
            let innerRoot: APIJSONValue
            if resp["data"].objectValue != nil {
                innerRoot = resp["data"]
            } else if let innerText = resp["data"].stringValue,
                      let innerData = innerText.data(using: .utf8),
                      let parsed = try? jsonDecoder.decode(APIJSONValue.self, from: innerData) {
                innerRoot = parsed
            } else {
                throw APIError.invalidResponse
            }
            guard let q36 = innerRoot["data"].string("q36") else {
                throw APIError.invalidResponse
            }
            let q16 = innerRoot["data"].string("q16") ?? ""
            record.q16 = q16
            record.q36 = q36
            record.qimeiSavedAtSec = ts
            PreferenceStore.writeQQDeviceSession(record, defaults: defaults)
            return q36
        }
        qimeiTask = task
        defer { qimeiTask = nil }
        return try await task.value
    }

    private func ensureSession(q36: String) async throws -> (uid: String, sid: String) {
        let nowSec = Int64(Date().timeIntervalSince1970)
        if let valid = record.validSession(nowSec: nowSec) {
            return valid
        }
        if let existing = sessionTask {
            return try await existing.value
        }
        let snapshot = record
        let task = Task<(uid: String, sid: String), Error> { [self] in
            let ts = Int64(Date().timeIntervalSince1970)
            let envelope: [String: Any] = [
                "comm": [
                    "ct": "11",
                    "cv": "20090008",
                    "v": "20090008",
                    "chid": "10003505",
                    "tmeAppID": "qqmusic",
                    "QIMEI36": q36,
                    "traceid": "10002_\(snapshot.guid)_\(ts)",
                    "OpenUDID": snapshot.guid,
                    "udid": snapshot.guid,
                    "OpenUDID2": snapshot.guid2,
                    "aid": snapshot.androidID,
                    "os_ver": "15",
                    "phonetype": "V2408A",
                ],
                "req_0": [
                    "module": "music.getSession.session",
                    "method": "GetSession",
                    "param": ["uid": "", "vkey": 0, "caller": 2],
                ],
            ]
            let body = try NativeMusicCrypto.compactJSONData(envelope)
            let root = try await postJSON(
                urlString: Self.unsignedCGI,
                body: body,
                headers: ["User-Agent": Self.androidUA]
            )
            let sess = root["req_0"]["data"]["session"]
            guard let uid = sess["uid"].text, let sid = sess["sid"].text else {
                throw APIError.invalidResponse
            }
            record.uid = uid
            record.sid = sid
            record.sessionSavedAtSec = ts
            PreferenceStore.writeQQDeviceSession(record, defaults: defaults)
            return (uid, sid)
        }
        sessionTask = task
        defer { sessionTask = nil }
        return try await task.value
    }

    private func postJSON(urlString: String, body: Data, headers: [String: String]) async throws -> APIJSONValue {
        guard let url = URL(string: urlString),
              url.scheme == "https",
              url.user == nil,
              url.password == nil,
              url.fragment == nil,
              let host = url.host?.lowercased(),
              host == "u.y.qq.com" || host == "api.tencentmusic.com" else {
            throw APIError.invalidRequest
        }
        var request = URLRequest(url: url)
        request.httpMethod = HTTPMethod.post.rawValue
        request.httpBody = body
        request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
        for (key, value) in headers {
            request.setValue(value, forHTTPHeaderField: key)
        }
        let (data, response) = try await transport.send(request)
        guard (200...299).contains(response.statusCode) else {
            throw APIError.server(status: response.statusCode, code: response.statusCode, key: nil, message: "", retryAfter: nil)
        }
        guard data.count <= Self.maxResponseBytes,
              let payload = try? jsonDecoder.decode(APIJSONValue.self, from: data) else {
            throw APIError.invalidResponse
        }
        return payload
    }

    // MARK: - 静态工具

    private static func buildWebComm() -> [String: Any] {
        [
            "ct": "24",
            "cv": "4747474",
            "platform": "yqq.json",
            "chid": "0",
            "uin": "0",
            "g_tk": "5381",
            "g_tk_new_20200303": "5381",
            "format": "json",
            "inCharset": "utf-8",
            "outCharset": "utf-8",
            "notice": "0",
            "need_new_code": "1",
        ]
    }

    private static func calcDeviceToken(_ value: String) throws -> String {
        try NativeMusicCrypto.aes128CBC(Data(value.utf8), key: deviceTokenKey, iv: deviceTokenIV).base64EncodedString()
    }

    private static func searchID() -> String {
        let e = UInt64.random(in: 1...20)
        let n = UInt64.random(in: 0...4_194_304)
        let r = UInt64(Int64(Date().timeIntervalSince1970 * 1000) % 86_400_000)
        return String((e << 54) + (n << 32) + r)
    }

    private static func randomHex(_ length: Int) -> String {
        (try? NativeMusicCrypto.randomString(length: length, alphabet: hexAlphabet))
            ?? String(NativeMusicCrypto.md5Hex(UUID().uuidString).prefix(length))
    }

    private static func syntheticLocalIP(fromMD5Hex hex: String) -> String {
        let bytes = Array(hex.utf8)
        func byteValue(_ high: UInt8, _ low: UInt8) -> Int {
            func nibble(_ ch: UInt8) -> Int {
                switch ch {
                case 48...57: Int(ch - 48)
                case 97...102: Int(ch - 87)
                default: 0
                }
            }
            return (nibble(high) << 4) | nibble(low)
        }
        guard bytes.count >= 4 else { return "192.168.1.2" }
        let third = byteValue(bytes[0], bytes[1])
        let fourth = byteValue(bytes[2], bytes[3]) % 253 + 2
        return "192.168.\(third).\(fourth)"
    }

    private static func mapCodeError(code: Int) -> APIError {
        let status: Int
        switch code {
        case 2001: status = 429
        case 1000, 104400, 104401: status = 401
        case 2000: status = 403
        case 40000: status = 400
        default: status = 200
        }
        return .server(status: status, code: code, key: nil, message: "", retryAfter: nil)
    }
}
