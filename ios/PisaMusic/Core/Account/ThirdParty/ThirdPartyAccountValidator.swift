import Foundation

/// 三方账号在线校验、资料/VIP 解析与续期（对齐 Android `ThirdPartyAccountsRepository`）。
/// 网络或网关临时异常抛出 `ThirdPartyAuthError.network`，由上层保留原状态与凭据。
final class ThirdPartyAccountValidator {
    private let gateway: MusicGatewayClient

    init(gateway: MusicGatewayClient) {
        self.gateway = gateway
    }

    struct ValidationOutcome: Sendable {
        var validity: ThirdPartyValidity
        var profile: ThirdPartyAccountProfile
        var updatedCookie: String? = nil
        var nextRefreshAt: Date? = nil
    }

    func validate(_ session: ThirdPartyStoredSession) async throws -> ValidationOutcome {
        guard session.provider.isCorePlatform else {
            return .init(validity: session.validity, profile: session.profile)
        }
        let config = try await gateway.configuration()
        switch session.provider {
        case .kg: return try await validateKG(session, config: config)
        case .kl: return try await validateKL(session, config: config)
        case .wy: return try await validateWY(session, config: config)
        case .qq: return try await validateQQ(session, config: config)
        default: return .init(validity: session.validity, profile: session.profile)
        }
    }

    func refresh(_ session: ThirdPartyStoredSession) async throws -> ValidationOutcome {
        guard session.provider.isCorePlatform else {
            return .init(validity: session.validity, profile: session.profile)
        }
        let config = try await gateway.configuration()
        switch session.provider {
        case .kg: return try await refreshKG(session, config: config)
        case .kl: return try await validateKL(session, config: config) // KL 不自动续期，仅复检
        case .wy: return try await refreshWY(session, config: config)
        case .qq: return try await refreshQQ(session, config: config)
        default: return .init(validity: session.validity, profile: session.profile)
        }
    }

    static func scheduleNextRefresh(provider: ThirdPartyProvider, cookie: String, from now: Date = .now) -> Date? {
        switch provider {
        case .kg:
            return now.addingTimeInterval(Double.random(in: 20...25) * 86_400)
        case .wy:
            return now.addingTimeInterval(Double.random(in: 30...170) * 86_400)
        case .qq:
            let base = now.addingTimeInterval(Double.random(in: 48...68) * 3_600)
            let map = ThirdPartyCookiePolicy.parseCookie(cookie)
            let createStr = map["musickey_create_time"] ?? map["musickeyCreateTime"]
            let expStr = map["key_expires_in"] ?? map["keyExpiresIn"]
            if let createStr, let expStr,
               let createVal = Double(createStr), let expSec = Double(expStr),
               createVal > 0, expSec > 0 {
                let createSec = createVal > 1_000_000_000_000 ? createVal / 1000 : createVal
                let safeEnd = Date(timeIntervalSince1970: createSec + expSec - 7200)
                if safeEnd > now {
                    return min(base, safeEnd)
                }
            }
            return base
        default:
            return nil
        }
    }

    // MARK: - MusicMembershipPolicy（对齐 Android `MusicMembershipPolicy.kt`）

    private static func parseMembershipFlag(_ raw: Any?) -> Bool? {
        if let boolVal = raw as? Bool { return boolVal }
        if let num = raw as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() {
                return num.boolValue
            }
            let text = num.stringValue
            if text == "1" { return true }
            if text == "0" { return false }
            return nil
        }
        guard let str = (raw as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) else {
            return nil
        }
        switch str {
        case "1", "true": return true
        case "0", "false": return false
        default: return nil
        }
    }

    private static func parseMembershipExpiry(_ raw: Any?) -> Date? {
        let text: String
        if let num = raw as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return nil }
            text = num.stringValue
        } else if let str = raw as? String {
            text = str.trimmingCharacters(in: .whitespacesAndNewlines)
        } else {
            return nil
        }
        guard !text.isEmpty else { return nil }
        if text.range(of: "^[0-9]{10,13}$", options: .regularExpression) != nil,
           let val = Int64(text) {
            let ms = val < 1_000_000_000_000 ? val * 1000 : val
            return Date(timeIntervalSince1970: TimeInterval(ms) / 1000.0)
        }
        let normalized = text.replacingOccurrences(of: " ", with: "T")
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        formatter.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
        if let date = formatter.date(from: normalized) {
            return date
        }
        return nil
    }

    private static func flagWithExpiry(_ value: Any?, end: Any?, now: Date = .now) -> Bool? {
        guard let active = parseMembershipFlag(value) else { return nil }
        let rawEnd: String
        if let end, !(end is NSNull) {
            if let num = end as? NSNumber {
                rawEnd = CFGetTypeID(num) == CFBooleanGetTypeID() ? "" : num.stringValue
            } else if let str = end as? String {
                rawEnd = str.trimmingCharacters(in: .whitespacesAndNewlines)
            } else {
                rawEnd = ""
            }
        } else {
            rawEnd = ""
        }
        let expires = parseMembershipExpiry(end)
        if expires == nil && !rawEnd.isEmpty && rawEnd != "0" && rawEnd != "null" {
            return nil
        }
        if let expires, active != (expires > now) {
            return nil
        }
        return active
    }

    // MARK: - KG

    private func validateKG(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        guard let base = gateway.sourceBaseURL(.kg, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("酷狗网关暂不可用")
        }
        let fields = ThirdPartyCookiePolicy.parseCookie(session.cookie)
        guard let cookieUID = fields["userid"], let token = fields["token"],
              ThirdPartyCookiePolicy.isValidKGUid(cookieUID),
              ThirdPartyCookiePolicy.isValidKGToken(token) else {
            return .init(validity: .expired, profile: session.profile)
        }
        var query = [URLQueryItem(name: "timestamp", value: nowMsString())]
        if let dfid = fields["dfid"], !dfid.isEmpty { query.append(.init(name: "dfid", value: dfid)) }
        let url = try gateway.buildURL(base: base, path: "user/vip/detail", query: query)
        let (data, http) = try await sendWrapped(.get, url: url, headers: ["Cookie": session.cookie], config: config)
        if http.statusCode == 502 { return .init(validity: .expired, profile: session.profile) }
        guard (200...299).contains(http.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let root = try parseJSON(data)
        if intField(root["error_code"]) == 20017 { return .init(validity: .expired, profile: session.profile) }
        guard intField(root["status"]) == 1,
              (intField(root["error_code"]) ?? 0) == 0,
              let nested = root["data"] as? [String: Any] else {
            throw ThirdPartyAuthError.network("酷狗状态校验异常")
        }
        if let respUID = stringField(nested["userid"]), !respUID.isEmpty, respUID != cookieUID {
            throw ThirdPartyAuthError.network("酷狗账号不匹配")
        }
        var profile = session.profile
        profile.userID = cookieUID
        if let nick = stringField(nested["nickname"]) ?? stringField(nested["username"]) { profile.nickname = nick }
        if let pic = normalizedHTTPS(stringField(nested["pic"]) ?? stringField(nested["avatar"])) { profile.avatarURL = pic }
        profile.isVIP = Self.flagWithExpiry(nested["is_vip"], end: nested["vip_end_time"])
        profile.vipType = intField(nested["vip_type"]) ?? profile.vipType
        return .init(validity: .valid, profile: profile, nextRefreshAt: session.nextRefreshAt ?? Self.scheduleNextRefresh(provider: .kg, cookie: session.cookie))
    }

    private func refreshKG(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        guard let base = gateway.sourceBaseURL(.kg, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("酷狗网关暂不可用")
        }
        let fields = ThirdPartyCookiePolicy.parseCookie(session.cookie)
        guard let uid = fields["userid"], let token = fields["token"],
              ThirdPartyCookiePolicy.isValidKGUid(uid),
              ThirdPartyCookiePolicy.isValidKGToken(token) else {
            return .init(validity: .expired, profile: session.profile)
        }
        var query: [URLQueryItem] = [
            .init(name: "token", value: token),
            .init(name: "userid", value: uid),
            .init(name: "x-key", value: "partialy"),
            .init(name: "res-dec", value: "1"),
            .init(name: "timestamp", value: nowMsString())
        ]
        if let dfid = fields["dfid"], !dfid.isEmpty { query.append(.init(name: "dfid", value: dfid)) }
        let vipType = fields["vip_type"] ?? "0"
        let vipToken = fields["vip_token"] ?? ""
        let syntheticCookie = "KUGOU_API_PLATFORM=undefined; token=\(token); userid=\(uid); vip_type=\(vipType); vip_token=\(vipToken)"
        let url = try gateway.buildURL(base: base, path: "login/token", query: query)
        let (data, http) = try await sendWrapped(.get, url: url, headers: ["Cookie": syntheticCookie], config: config)
        if http.statusCode == 502 { return .init(validity: .expired, profile: session.profile) }
        guard (200...299).contains(http.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let root = try parseJSON(data)
        if intField(root["error_code"]) == 20017 { return .init(validity: .expired, profile: session.profile) }
        guard intField(root["status"]) == 1,
              let nested = root["data"] as? [String: Any],
              let newToken = stringField(nested["token"]),
              ThirdPartyCookiePolicy.isValidKGToken(newToken),
              let newUID = stringField(nested["userid"]),
              newUID == uid else {
            throw ThirdPartyAuthError.network("酷狗刷新凭证无效")
        }
        var extra: [String: String] = [
            "vip_type": stringField(nested["vip_type"]) ?? "0",
            "vip_token": stringField(nested["vip_token"]) ?? ""
        ]
        if let t1 = stringField(nested["t1"]) { extra["t1"] = t1 }
        let updatedCookie = ThirdPartyCookiePolicy.refreshSanitizedKGCookie(
            existingCookie: session.cookie,
            profile: .kg,
            userID: uid,
            newToken: newToken,
            extra: extra
        )
        var nextSession = session
        nextSession.cookie = updatedCookie
        var outcome = try await validateKG(nextSession, config: config)
        outcome.updatedCookie = updatedCookie
        outcome.nextRefreshAt = Self.scheduleNextRefresh(provider: .kg, cookie: updatedCookie)
        return outcome
    }

    // MARK: - KL

    private func validateKL(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        guard let base = gateway.sourceBaseURL(.kgLite, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("概念版网关暂不可用")
        }
        let fields = ThirdPartyCookiePolicy.parseCookie(session.cookie)
        let expectedUID = fields["userid"] ?? session.profile.userID ?? ""
        let nonce = UUID().uuidString.lowercased()
        let infoURL = try gateway.buildURL(base: base, path: "user/info", query: [.init(name: "timestamp", value: nowMsString()), .init(name: "pisa_login_nonce", value: nonce)])
        let vipURL = try gateway.buildURL(base: base, path: "user/vip/detail", query: [.init(name: "timestamp", value: nowMsString()), .init(name: "pisa_login_nonce", value: nonce)])
        async let infoReq = sendWrapped(.get, url: infoURL, headers: ["Cookie": session.cookie], config: config)
        async let vipReq = sendWrapped(.get, url: vipURL, headers: ["Cookie": session.cookie], config: config)
        let (infoData, infoHTTP) = try await infoReq
        if infoHTTP.statusCode == 502 { return .init(validity: .expired, profile: session.profile) }
        guard (200...299).contains(infoHTTP.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let infoRoot = try parseJSON(infoData)
        if intField(infoRoot["error_code"]) == 20017 { return .init(validity: .expired, profile: session.profile) }
        guard intField(infoRoot["status"]) == 1, (intField(infoRoot["error_code"]) ?? 0) == 0 else {
            throw ThirdPartyAuthError.network("概念版状态校验异常")
        }
        let infoDataObj = (infoRoot["data"] as? [String: Any]) ?? infoRoot
        if let respUID = stringField(infoDataObj["userid"]), !respUID.isEmpty, !expectedUID.isEmpty, respUID != expectedUID {
            throw ThirdPartyAuthError.network("概念版账号不匹配")
        }
        var profile = session.profile
        if let nick = stringField(infoDataObj["nickname"]) ?? stringField(infoDataObj["username"]) { profile.nickname = nick }
        if let pic = normalizedHTTPS(stringField(infoDataObj["pic"])) { profile.avatarURL = pic }
        profile.isVIP = nil
        if let (vipData, vipHTTP) = try? await vipReq,
           (200...299).contains(vipHTTP.statusCode),
           let vipRoot = try? parseJSON(vipData),
           intField(vipRoot["error_code"]) != 20017,
           intField(vipRoot["status"]) == 1 {
            let vipDataObj = (vipRoot["data"] as? [String: Any]) ?? vipRoot
            profile.isVIP = Self.flagWithExpiry(vipDataObj["is_vip"], end: vipDataObj["vip_end_time"])
        }
        return .init(validity: .valid, profile: profile)
    }

    // MARK: - WY

    private func validateWY(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        guard ThirdPartyCookiePolicy.extractMusicU(from: session.cookie) != nil else {
            return .init(validity: .expired, profile: session.profile)
        }
        guard let base = gateway.sourceBaseURL(.wy, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("网易云网关暂不可用")
        }
        let accountURL = try gateway.buildURL(base: base, path: "user/account", query: [.init(name: "timestamp", value: nowMsString())])
        let (data, http) = try await sendWrapped(.get, url: accountURL, headers: ["Cookie": session.cookie], config: config)
        guard (200...299).contains(http.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let root = try parseJSON(data)
        // 对齐 Android：非 200 视为协议/服务端异常，不能误判为已过期。
        guard intField(root["code"]) == 200 else {
            throw ThirdPartyAuthError.network("网易云状态响应异常")
        }
        let accountObj = root["account"] as? [String: Any]
        let profileObj = root["profile"] as? [String: Any]
        let accountID = stringField(accountObj?["id"])
        let profileID = stringField(profileObj?["userId"])
        if let accountID, let profileID, !accountID.isEmpty, !profileID.isEmpty, accountID != profileID {
            return .init(validity: .expired, profile: session.profile)
        }
        guard let uid = profileID ?? accountID, uid != "0",
              (accountObj?["anonimousUser"] as? Bool) != true,
              (accountObj?["anonymousUser"] as? Bool) != true else {
            return .init(validity: .expired, profile: session.profile)
        }
        if let storedUID = session.profile.userID, !storedUID.isEmpty, storedUID != uid {
            return .init(validity: .expired, profile: session.profile)
        }
        var profile = session.profile
        profile.userID = uid
        profile.username = stringField(accountObj?["userName"]) ?? profile.username
        profile.nickname = stringField(profileObj?["nickname"]) ?? profile.nickname
        profile.avatarURL = normalizedHTTPS(stringField(profileObj?["avatarUrl"])) ?? profile.avatarURL
        profile.backgroundURL = normalizedHTTPS(stringField(profileObj?["backgroundUrl"])) ?? profile.backgroundURL
        profile.isVIP = try? await fetchWYVIP(uid: uid, cookie: session.cookie, base: base, config: config)
        return .init(validity: .valid, profile: profile, nextRefreshAt: session.nextRefreshAt ?? Self.scheduleNextRefresh(provider: .wy, cookie: session.cookie))
    }

    private func fetchWYVIP(uid: String, cookie: String, base: URL, config: GatewayBootstrap) async throws -> Bool? {
        let url = try gateway.buildURL(base: base, path: "vip/info/v2", query: [.init(name: "uid", value: uid), .init(name: "timestamp", value: nowMsString())])
        let (data, http) = try await sendWrapped(.get, url: url, headers: ["Cookie": cookie], config: config)
        guard (200...299).contains(http.statusCode),
              let root = try? parseJSON(data),
              intField(root["code"]) == 200,
              let nested = root["data"] as? [String: Any] else { return nil }
        if let returnedUID = stringField(nested["userId"]), returnedUID != uid {
            return nil
        }
        let serverNow = doubleField(nested["now"])
        let nowMs = (serverNow != nil && serverNow! >= 1_000_000_000_000) ? serverNow! : (Date().timeIntervalSince1970 * 1000)
        var expireTimes: [Double?] = []
        for key in ["associator", "musicPackage", "redplus"] {
            if !nested.keys.contains(key) {
                expireTimes.append(nil)
            } else if nested[key] is NSNull {
                expireTimes.append(0)
            } else if let entry = nested[key] as? [String: Any], let exp = doubleField(entry["expireTime"]), exp >= 0 {
                expireTimes.append(exp)
            } else {
                expireTimes.append(nil)
            }
        }
        if expireTimes.contains(where: { ($0 ?? -1) > nowMs }) { return true }
        if expireTimes.allSatisfy({ $0 != nil }) { return false }
        return nil
    }

    private func refreshWY(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        guard ThirdPartyCookiePolicy.extractMusicU(from: session.cookie) != nil else {
            return .init(validity: .expired, profile: session.profile)
        }
        guard let base = gateway.sourceBaseURL(.wy, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("网易云网关暂不可用")
        }
        let url = try gateway.buildURL(base: base, path: "login/refresh", query: [.init(name: "timestamp", value: nowMsString())])
        let (data, http) = try await sendWrapped(.get, url: url, headers: ["Cookie": session.cookie], config: config)
        guard (200...299).contains(http.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let root = try parseJSON(data)
        guard intField(root["code"]) == 200,
              let rawCookie = stringField(root["cookie"]),
              let newMusicU = ThirdPartyCookiePolicy.extractMusicU(from: rawCookie) else {
            throw ThirdPartyAuthError.protocolError("网易云续期未返回有效凭据")
        }
        let updatedCookie = ThirdPartyCookiePolicy.replaceWYMusicU(in: session.cookie, with: newMusicU)
        var next = session
        next.cookie = updatedCookie
        var outcome = try await validateWY(next, config: config)
        outcome.updatedCookie = updatedCookie
        outcome.nextRefreshAt = Self.scheduleNextRefresh(provider: .wy, cookie: updatedCookie)
        return outcome
    }

    // MARK: - QQ

    private func validateQQ(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        guard let base = gateway.sourceBaseURL(.qq, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐网关暂不可用")
        }
        let headers = ["X-Music-Credential": session.cookie]
        let checkURL = try gateway.buildURL(base: base, path: "qq/login/check_expired", query: [])
        let (checkData, checkHTTP) = try await sendWrapped(.get, url: checkURL, headers: headers, config: config)
        guard (200...299).contains(checkHTTP.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let checkRoot = try parseJSON(checkData)
        guard intField(checkRoot["code"]) == 0 else {
            throw ThirdPartyAuthError.network("QQ 状态校验异常")
        }
        let expired: Bool
        if let directBool = checkRoot["data"] as? Bool {
            expired = directBool
        } else if let checkPayload = checkRoot["data"] as? [String: Any],
                  let nestedBool = checkPayload["expired"] as? Bool {
            expired = nestedBool
        } else {
            throw ThirdPartyAuthError.network("QQ 登录状态响应无效")
        }
        if expired { return .init(validity: .expired, profile: session.profile) }

        async let vipTask = fetchQQVIP(headers: headers, base: base, config: config)
        async let profileTask = fetchQQProfile(session: session, headers: headers, base: base, config: config)
        var profile = await profileTask
        profile.isVIP = try? await vipTask
        return .init(validity: .valid, profile: profile, nextRefreshAt: session.nextRefreshAt ?? Self.scheduleNextRefresh(provider: .qq, cookie: session.cookie))
    }

    private func fetchQQProfile(
        session: ThirdPartyStoredSession,
        headers: [String: String],
        base: URL,
        config: GatewayBootstrap
    ) async -> ThirdPartyAccountProfile {
        var profile = session.profile
        let map = ThirdPartyCookiePolicy.parseCookie(session.cookie)
        let uin = ThirdPartyCookiePolicy.normalizeQQUID(map["musicid"] ?? map["uin"] ?? map["wxuin"] ?? session.profile.userID)
        let euin = ["encrypt_uin", "euin", "encuin", "encryptUin"]
            .compactMap { ThirdPartyCookiePolicy.decodeQQEncryptedID(map[$0]) }
            .first

        var fetchedName: String?
        var fetchedAvatar: String?

        if let euin {
            let encodedEuin = NativeMusicCrypto.percentEncodeRFC3986(euin)
            if let hpURL = try? gateway.buildURL(base: base, path: "qq/user/\(encodedEuin)/homepage", query: []),
               let (hpData, hpHTTP) = try? await sendWrapped(.get, url: hpURL, headers: headers, config: config),
               (200...299).contains(hpHTTP.statusCode),
               let hpRoot = try? parseJSON(hpData),
               intField(hpRoot["code"]) == 0,
               let hpInfo = (hpRoot["data"] as? [String: Any])?["base_info"] as? [String: Any] {
                let returnedEuin = ThirdPartyCookiePolicy.decodeQQEncryptedID(stringField(hpInfo["encrypted_uin"]))
                if returnedEuin == euin {
                    fetchedName = stringField(hpInfo["name"])
                    fetchedAvatar = normalizedHTTPS(stringField(hpInfo["avatar"]))
                }
            }
        }

        // 对齐 Android `QqAccountRepository.getProfile`：主页缺失昵称或头像时回退自建歌单所有者信息。
        if (fetchedName == nil || fetchedAvatar == nil), let uin {
            if let listURL = try? gateway.buildURL(base: base, path: "qq/user/\(uin)/created_songlists", query: []),
               let (listData, listHTTP) = try? await sendWrapped(.get, url: listURL, headers: headers, config: config),
               (200...299).contains(listHTTP.statusCode),
               let listRoot = try? parseJSON(listData),
               intField(listRoot["code"]) == 0,
               let playlists = (listRoot["data"] as? [String: Any])?["playlists"] as? [[String: Any]] {
                for row in playlists {
                    guard ThirdPartyCookiePolicy.normalizeQQUID(stringField(row["uin"])) == uin else { continue }
                    if fetchedName == nil { fetchedName = stringField(row["nick"]) }
                    if fetchedAvatar == nil { fetchedAvatar = normalizedHTTPS(stringField(row["avatar"])) }
                    if fetchedName != nil && fetchedAvatar != nil { break }
                }
            }
        }

        if let fetchedName { profile.nickname = fetchedName }
        if let fetchedAvatar { profile.avatarURL = fetchedAvatar }
        return profile
    }

    private func fetchQQVIP(headers: [String: String], base: URL, config: GatewayBootstrap) async throws -> Bool? {
        let url = try gateway.buildURL(base: base, path: "qq/user/get_vip_info", query: [])
        let (data, http) = try await sendWrapped(.get, url: url, headers: headers, config: config)
        guard (200...299).contains(http.statusCode),
              let root = try? parseJSON(data),
              intField(root["code"]) == 0,
              let nested = root["data"] as? [String: Any] else { return nil }
        let identity = nested["identity"] as? [String: Any]
        let flags: [Bool?] = [
            Self.parseMembershipFlag(nested["svip"]),
            Self.parseMembershipFlag(identity?["vip"]),
            Self.flagWithExpiry(identity?["huge_vip"], end: identity?["huge_vip_end"])
        ]
        if flags.contains(true) { return true }
        if flags.allSatisfy({ $0 == false }) { return false }
        return nil
    }

    private func refreshQQ(_ session: ThirdPartyStoredSession, config: GatewayBootstrap) async throws -> ValidationOutcome {
        // 微信登录仅校验不续期（与 Android 一致）。
        if ThirdPartyCookiePolicy.isQQWeChatCookie(session.cookie) {
            return try await validateQQ(session, config: config)
        }
        let old = ThirdPartyCookiePolicy.parseCookie(session.cookie)
        guard let expectedUID = ThirdPartyCookiePolicy.normalizeQQUID(session.profile.userID ?? old["musicid"] ?? old["uin"] ?? old["wxuin"]) else {
            return .init(validity: .expired, profile: session.profile)
        }
        guard let base = gateway.sourceBaseURL(.qq, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐网关暂不可用")
        }
        let url = try gateway.buildURL(base: base, path: "qq/login/refresh_credential", query: [])
        let (data, http) = try await sendWrapped(.get, url: url, headers: ["X-Music-Credential": session.cookie], config: config)
        guard (200...299).contains(http.statusCode) else { throw ThirdPartyAuthError.network("网络错误，状态更新失败") }
        let root = try parseJSON(data)
        guard intField(root["code"]) == 0,
              let cred = root["data"] as? [String: Any] else {
            throw ThirdPartyAuthError.protocolError("QQ 续期请求失败")
        }
        let newID = ThirdPartyCookiePolicy.normalizeQQUID(stringField(cred["musicid"]))
        let returnedStrID = stringField(cred["str_musicid"])
        guard newID == expectedUID,
              (returnedStrID == nil || ThirdPartyCookiePolicy.normalizeQQUID(returnedStrID) == expectedUID) else {
            throw ThirdPartyAuthError.protocolError("QQ 刷新返回的账号不匹配")
        }
        guard let newKey = stringField(cred["musickey"]),
              ThirdPartyCookiePolicy.isMeaningfulValue(newKey),
              ThirdPartyCookiePolicy.isValidCookieValue(newKey) else {
            throw ThirdPartyAuthError.protocolError("QQ 刷新未返回有效凭证")
        }

        // 对齐 Android `QqAccountRepository.refresh`：保留原网页登录字段与 OAuth 续期字段。
        var refreshed: [String: String] = [
            "musicid": expectedUID,
            "str_musicid": expectedUID,
            "musickey": newKey
        ]
        let webIDKey = old["login_type"] == "2" ? "wxuin" : (old["uin"] != nil ? "uin" : "wxuin")
        if let webIDVal = old[webIDKey], ThirdPartyCookiePolicy.normalizeQQUID(webIDVal) == expectedUID {
            refreshed[webIDKey] = webIDVal
            if let type = old["login_type"], !type.isEmpty { refreshed["login_type"] = type }
            refreshed["qm_keyst"] = newKey
            refreshed["qqmusic_key"] = newKey
        }
        let refreshFields: [(String, String)] = [
            ("openid", "psrf_qqopenid"),
            ("unionid", "psrf_qqunionid"),
            ("access_token", "psrf_qqaccess_token"),
            ("refresh_token", "psrf_qqrefresh_token"),
            ("expired_at", "expired_at"),
            ("refresh_key", "refresh_key")
        ]
        for (name, alias) in refreshFields {
            let value = stringField(cred[name]) ?? old[name] ?? old[alias]
            if let value, !value.isEmpty, ThirdPartyCookiePolicy.isValidCookieValue(value) {
                refreshed[name] = value
            }
        }
        let existingEuin = ["euin", "encuin", "encryptUin", "encrypt_uin"].compactMap { old[$0] }.first
        if let encryptedID = stringField(cred["encryptUin"]) ?? stringField(cred["encrypt_uin"]) ?? existingEuin,
           ThirdPartyCookiePolicy.isValidCookieValue(encryptedID) {
            refreshed["euin"] = encryptedID
        }
        let updatedCookie = ThirdPartyCookiePolicy.formatCookie(refreshed.sorted { $0.key < $1.key })
        var next = session
        next.cookie = updatedCookie
        var outcome = try await validateQQ(next, config: config)
        guard outcome.validity == .valid else {
            throw ThirdPartyAuthError.expired("QQ 刷新后的凭证已过期")
        }
        outcome.updatedCookie = updatedCookie
        outcome.nextRefreshAt = Self.scheduleNextRefresh(provider: .qq, cookie: updatedCookie)
        return outcome
    }

    // MARK: - 辅助方法

    private func sendWrapped(_ method: HTTPMethod, url: URL, headers: [String: String], config: GatewayBootstrap) async throws -> (Data, HTTPURLResponse) {
        do {
            return try await gateway.sendSigned(method, url: url, extraHeaders: headers, snapshot: config)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw ThirdPartyAuthError.network("网络错误，状态更新失败")
        }
    }

    private func nowMsString() -> String {
        String(Int64(Date().timeIntervalSince1970 * 1000))
    }

    private func normalizedHTTPS(_ raw: String?) -> String? {
        guard let raw, !raw.isEmpty else { return nil }
        if raw.hasPrefix("//") { return "https:" + raw }
        if raw.hasPrefix("http://") { return "https://" + raw.dropFirst(7) }
        return raw.hasPrefix("https://") ? raw : nil
    }

    private func parseJSON(_ data: Data) throws -> [String: Any] {
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw ThirdPartyAuthError.network("服务返回格式异常")
        }
        return object
    }

    private func stringField(_ value: Any?) -> String? {
        if let str = value as? String {
            let trimmed = str.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        if let num = value as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return num.boolValue ? "true" : "false" }
            return num.stringValue
        }
        return nil
    }

    private func intField(_ value: Any?) -> Int? {
        if let num = value as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return nil }
            return num.intValue
        }
        if let str = value as? String { return Int(str.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return nil
    }

    private func doubleField(_ value: Any?) -> Double? {
        if let num = value as? NSNumber {
            if CFGetTypeID(num) == CFBooleanGetTypeID() { return nil }
            return num.doubleValue
        }
        if let str = value as? String { return Double(str.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return nil
    }
}
