import Foundation
import CryptoKit

/// 对齐 Android `ThirdPartyCookiePolicy`、`QqWebLoginPolicy`、`ProxySourceLoginProtocol`、`KgDeviceContext` 与 `WebMusicLoginSpec`。
nonisolated enum ThirdPartyCookiePolicy {
    private static let cookieAttributes: Set<String> = [
        "path", "domain", "expires", "max-age", "httponly", "secure", "samesite", "priority", "partitioned", "version", "comment"
    ]

    private static let cookieNameRegex = try! NSRegularExpression(pattern: "^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
    private static let wyTerminalAllowlistRegex = try! NSRegularExpression(pattern: "^(MUSIC_[A-Za-z0-9_]+|__csrf|NMTID|WNMCID|WEVNSM|os|appver)$")
    private static let kgUIDRegex = try! NSRegularExpression(pattern: "^[1-9][0-9]{0,29}$")
    private static let qqEncryptedIDRegex = try! NSRegularExpression(pattern: "^[A-Za-z0-9_+*/=\\-]{1,128}$")

    static func isMeaningfulValue(_ value: String?) -> Bool {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return false
        }
        let lower = trimmed.lowercased()
        return lower != "null" && lower != "undefined"
    }

    static func isValidCookieName(_ name: String) -> Bool {
        guard !name.isEmpty else { return false }
        let range = NSRange(name.startIndex..<name.endIndex, in: name)
        return cookieNameRegex.firstMatch(in: name, options: [], range: range) != nil
    }

    static func isValidCookieValue(_ value: String) -> Bool {
        guard !value.isEmpty else { return false }
        return value.utf8.allSatisfy { byte in
            byte >= 0x21 && byte <= 0x7E && byte != 0x3B
        }
    }

    static func matchesWYAllowlist(_ name: String) -> Bool {
        guard !name.isEmpty else { return false }
        let range = NSRange(name.startIndex..<name.endIndex, in: name)
        return wyTerminalAllowlistRegex.firstMatch(in: name, options: [], range: range) != nil
    }

    static func parseCookie(_ raw: String) -> [String: String] {
        var result: [String: String] = [:]
        for part in raw.split(separator: ";") {
            let trimmed = part.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let eq = trimmed.firstIndex(of: "=") else { continue }
            let key = String(trimmed[..<eq]).trimmingCharacters(in: .whitespacesAndNewlines)
            let value = String(trimmed[trimmed.index(after: eq)...]).trimmingCharacters(in: .whitespacesAndNewlines)
            guard isValidCookieName(key), !cookieAttributes.contains(key.lowercased()) else { continue }
            result[key] = value
        }
        return result
    }

    static func formatCookie(_ pairs: [(String, String)]) -> String {
        pairs.compactMap { key, value in
            let k = key.trimmingCharacters(in: .whitespacesAndNewlines)
            let v = value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard isValidCookieName(k), isValidCookieValue(v) else { return nil }
            return "\(k)=\(v)"
        }.joined(separator: "; ")
    }

    static func sha256Hex(_ value: String) -> String {
        let digest = SHA256.hash(data: Data(value.utf8))
        return NativeMusicCrypto.hexLower(digest, capacityHint: 64)
    }

    // MARK: - KG / KL

    static func isValidDFID(_ value: String?) -> Bool {
        guard let value, value != "-", isMeaningfulValue(value) else { return false }
        return value.range(of: "^[a-zA-Z0-9_-]{8,64}$", options: .regularExpression) != nil
    }

    static func isValidKGUid(_ value: String?) -> Bool {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines), !trimmed.isEmpty else {
            return false
        }
        let range = NSRange(trimmed.startIndex..<trimmed.endIndex, in: trimmed)
        return kgUIDRegex.firstMatch(in: trimmed, options: [], range: range) != nil
    }

    static func isValidKGToken(_ value: String?) -> Bool {
        guard let trimmed = value?.trimmingCharacters(in: .whitespacesAndNewlines),
              isMeaningfulValue(trimmed),
              trimmed.utf8.count <= 4096 else {
            return false
        }
        return trimmed.utf8.allSatisfy { byte in
            byte >= 32 && byte <= 126 && byte != 0x3B
        }
    }

    private static func isValidKGHeaderCookieValue(_ value: String) -> Bool {
        value.utf8.allSatisfy { byte in
            byte >= 32 && byte <= 126 && byte != 0x3B
        }
    }

    static func buildSanitizedKGCookie(
        profile: KGProtocolProfile,
        userID: String,
        token: String,
        binding: KGAccountDeviceBinding,
        extra: [String: String] = [:]
    ) -> String {
        var pairs: [(String, String)] = [
            ("KUGOU_API_PLATFORM", profile.isLite ? "lite" : "undefined"),
            ("userid", userID),
            ("token", token),
            ("KUGOU_API_GUID", binding.guid),
            ("KUGOU_API_MID", binding.mid),
            ("mid", binding.mid),
            ("uuid", binding.guid)
        ]
        if let dfid = binding.dfid, isValidDFID(dfid) {
            pairs.append(("dfid", dfid))
        }
        if let dev = binding.dev?.trimmingCharacters(in: .whitespacesAndNewlines),
           !dev.isEmpty, isValidKGHeaderCookieValue(dev) {
            pairs.append(("KUGOU_API_DEV", dev))
        }
        if let mac = binding.mac?.trimmingCharacters(in: .whitespacesAndNewlines),
           !mac.isEmpty, isValidKGHeaderCookieValue(mac) {
            pairs.append(("KUGOU_API_MAC", mac))
        }
        let allowedExtra = ["vip_type", "vip_token", "t1", "t"]
        for key in allowedExtra {
            if let value = extra[key], isMeaningfulValue(value) {
                pairs.append((key, value))
            }
        }
        return formatCookie(pairs)
    }

    static func refreshSanitizedKGCookie(
        existingCookie: String,
        profile: KGProtocolProfile,
        userID: String,
        newToken: String,
        extra: [String: String] = [:]
    ) -> String {
        var fields = parseCookie(existingCookie)
        let allowedKeys: Set<String> = [
            "KUGOU_API_PLATFORM", "token", "userid", "vip_type", "vip_token",
            "dfid", "t", "t1", "mid", "uuid", "KUGOU_API_MID", "KUGOU_API_GUID", "kg_mid", "kg_dfid"
        ]
        fields = fields.filter { allowedKeys.contains($0.key) && isMeaningfulValue($0.value) }
        fields["KUGOU_API_PLATFORM"] = profile.isLite ? "lite" : "undefined"
        fields["userid"] = userID
        fields["token"] = newToken

        let vipType = extra["vip_type"]?.trimmingCharacters(in: .whitespacesAndNewlines)
        if let vipType, isMeaningfulValue(vipType) {
            fields["vip_type"] = vipType
        } else if !profile.isLite && !isMeaningfulValue(fields["vip_type"]) {
            fields["vip_type"] = "0"
        }

        if let rawVipToken = extra["vip_token"] {
            let trimmed = rawVipToken.trimmingCharacters(in: .whitespacesAndNewlines)
            if isMeaningfulValue(trimmed) {
                fields["vip_token"] = trimmed
            } else {
                fields.removeValue(forKey: "vip_token")
            }
        }

        for (k, v) in extra where allowedKeys.contains(k) && k != "vip_type" && k != "vip_token" {
            let trimmed = v.trimmingCharacters(in: .whitespacesAndNewlines)
            if isMeaningfulValue(trimmed) {
                fields[k] = trimmed
            }
        }
        return formatCookie(fields.sorted { $0.key < $1.key })
    }

    // MARK: - WY

    static func extractMusicU(from rawCookie: String) -> String? {
        let map = parseCookie(rawCookie)
        guard let value = map["MUSIC_U"], isMeaningfulValue(value), isValidCookieValue(value) else { return nil }
        return value
    }

    static func extractMusicU(fromSetCookieHeaders headers: [String]) -> String? {
        for header in headers {
            if let musicU = extractMusicU(from: header) { return musicU }
        }
        return nil
    }

    static func buildSanitizedWYCookie(from rawCookies: [String]) -> String? {
        var map: [String: String] = [:]
        for raw in rawCookies {
            for (key, value) in parseCookie(raw) {
                guard matchesWYAllowlist(key), isMeaningfulValue(value), isValidCookieValue(value) else { continue }
                map[key] = value
            }
        }
        guard let musicU = map["MUSIC_U"], isMeaningfulValue(musicU) else { return nil }
        return formatCookie(map.sorted { $0.key < $1.key })
    }

    static func replaceWYMusicU(in existingCookie: String, with newMusicU: String) -> String {
        var map = parseCookie(existingCookie).filter { isMeaningfulValue($0.value) && isValidCookieValue($0.value) }
        map["MUSIC_U"] = newMusicU
        return formatCookie(map.sorted { $0.key < $1.key })
    }

    // MARK: - QQ

    static func normalizeQQUID(_ raw: String?) -> String? {
        guard var value = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !value.isEmpty else { return nil }
        if value.hasPrefix("o") || value.hasPrefix("O") { value.removeFirst() }
        while value.count > 1 && value.hasPrefix("0") { value.removeFirst() }
        guard value.range(of: "^[1-9][0-9]{0,29}$", options: .regularExpression) != nil else { return nil }
        return value
    }

    static func decodeQQEncryptedID(_ value: String?) -> String? {
        guard let raw = value?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty else { return nil }
        let safePlus = raw.replacingOccurrences(of: "+", with: "%2B")
        guard let decoded = safePlus.removingPercentEncoding?.trimmingCharacters(in: .whitespacesAndNewlines),
              !decoded.isEmpty else {
            return nil
        }
        let range = NSRange(decoded.startIndex..<decoded.endIndex, in: decoded)
        return qqEncryptedIDRegex.firstMatch(in: decoded, options: [], range: range) != nil ? decoded : nil
    }

    static func isQQWeChatCookie(_ cookie: String) -> Bool {
        let map = parseCookie(cookie)
        let key = map["musickey"] ?? map["qm_keyst"] ?? map["qqmusic_key"] ?? ""
        return map["login_type"] == "2" || key.hasPrefix("W_X")
    }

    /// 与 Android `ProxySourceLoginProtocol.serializeQqCredentialMap` 保持同契约。
    static func serializeQQCredential(from json: [String: Any]) -> (cookie: String, userID: String, euin: String?, loginType: String)? {
        var map: [String: String] = [:]
        var hasStrID = false
        var hasNumID = false
        for (key, value) in json {
            if value is NSNull { continue }
            let stringValue: String?
            if let str = value as? String {
                stringValue = str.trimmingCharacters(in: .whitespacesAndNewlines)
            } else if let num = value as? NSNumber {
                stringValue = num.stringValue
            } else {
                stringValue = nil
            }
            if key == "str_musicid" { hasStrID = true }
            if key == "musicid" { hasNumID = true }
            if let stringValue {
                map[key] = stringValue
            }
        }

        let strID = hasStrID ? normalizeQQUID(map["str_musicid"]) : nil
        let numID = hasNumID ? normalizeQQUID(map["musicid"]) : nil
        if hasStrID && strID == nil { return nil }
        if hasNumID && numID == nil { return nil }
        if let strID, let numID, strID != numID { return nil }
        guard let userID = strID ?? numID else { return nil }

        guard let musicKey = map["musickey"]?.trimmingCharacters(in: .whitespacesAndNewlines),
              isMeaningfulValue(musicKey),
              isValidCookieValue(musicKey) else {
            return nil
        }

        let isWeChat = musicKey.hasPrefix("W_X")
        let loginType = isWeChat ? "2" : "1"
        var pairs: [(String, String)] = [
            ("musicid", userID),
            ("str_musicid", userID),
            ("musickey", musicKey),
            ("qm_keyst", musicKey),
            ("qqmusic_key", musicKey),
            (isWeChat ? "wxuin" : "uin", userID),
            ("login_type", loginType)
        ]

        let extraMappings: [(target: String, candidates: [String])] = [
            ("openid", ["openid", "psrf_qqopenid"]),
            ("refresh_token", ["refresh_token", "psrf_qqrefresh_token"]),
            ("access_token", ["access_token", "psrf_qqaccess_token"]),
            ("unionid", ["unionid", "psrf_qqunionid"]),
            ("expired_at", ["expired_at", "psrf_access_token_expiresAt"]),
            ("refresh_key", ["refresh_key", "psrf_musickey_refresh"]),
            ("musickey_create_time", ["musickey_create_time", "musickeyCreateTime"]),
            ("key_expires_in", ["key_expires_in", "keyExpiresIn"]),
            ("first_login", ["first_login", "firstLogin"]),
            ("bind_account_type", ["bind_account_type", "bindAccountType"]),
            ("need_refresh_key_in", ["need_refresh_key_in", "needRefreshKeyIn"]),
            ("encrypt_uin", ["encrypt_uin", "encryptUin", "euin", "encuin"])
        ]
        var euin: String?
        for item in extraMappings {
            if let value = item.candidates.compactMap({ map[$0] }).first(where: { !$0.isEmpty }),
               isValidCookieValue(value) {
                pairs.append((item.target, value))
                if item.target == "encrypt_uin" {
                    euin = decodeQQEncryptedID(value)
                }
            }
        }

        let rawSDKLoginType = ["login_type", "loginType"]
            .compactMap { map[$0] }
            .first(where: { !$0.isEmpty }) ?? (isWeChat ? "1" : "2")
        if isValidCookieValue(rawSDKLoginType) {
            pairs.append(("loginType", rawSDKLoginType))
        }

        let cookie = formatCookie(pairs)
        guard !cookie.isEmpty, cookie.utf8.count <= 16_384 else { return nil }
        return (cookie, userID, euin, loginType)
    }

    /// 与 Android `QqWebLoginPolicy.pick` 保持同契约：保留全部合法网页 Cookie 字段。
    static func pickQQWebCookie(from rawMap: [String: String]) -> (cookie: String, userID: String, euin: String?, loginType: String)? {
        var pickedPairs: [(String, String)] = []
        var pickedMap: [String: String] = [:]
        for (rawKey, rawValue) in rawMap.sorted(by: { $0.key < $1.key }) {
            let name = rawKey.trimmingCharacters(in: .whitespacesAndNewlines)
            let value = rawValue.trimmingCharacters(in: .whitespacesAndNewlines)
            guard isValidCookieName(name),
                  !cookieAttributes.contains(name.lowercased()),
                  value.utf8.count <= 16_384,
                  isValidCookieValue(value) else {
                continue
            }
            pickedMap[name] = value
            pickedPairs.append((name, value))
        }

        let rawID: String?
        switch pickedMap["login_type"] {
        case "2": rawID = pickedMap["wxuin"]
        case nil: rawID = pickedMap["uin"] ?? pickedMap["wxuin"]
        default: rawID = pickedMap["uin"]
        }
        guard let userID = normalizeQQUID(pickedMap["musicid"] ?? rawID ?? pickedMap["userid"]) else {
            return nil
        }
        if let rawID, normalizeQQUID(rawID) != userID {
            return nil
        }
        let hasKey = ["qm_keyst", "qqmusic_key", "musickey", "music_key"].contains { key in
            isMeaningfulValue(pickedMap[key])
        }
        guard hasKey else { return nil }

        let euin = ["euin", "encuin", "encryptUin", "encrypt_uin"].compactMap { decodeQQEncryptedID(pickedMap[$0]) }.first
        let cookie = formatCookie(pickedPairs)
        guard !cookie.isEmpty, cookie.utf8.count <= 65_536 else { return nil }
        let loginType = isQQWeChatCookie(cookie) ? "2" : "1"
        return (cookie, userID, euin, loginType)
    }

    static func mergeQQCookie(existing: String, updates: [String: String]) -> String {
        var map = parseCookie(existing)
        for (key, value) in updates where isValidCookieName(key) && isValidCookieValue(value) {
            map[key] = value
        }
        return formatCookie(map.sorted { $0.key < $1.key })
    }
}

/// 网页登录配置（WY / QQ 兜底，咪咕 / 5sing / 千千主入口）。
nonisolated struct WebMusicLoginSpec: Sendable {
    static let desktopUserAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    let provider: ThirdPartyProvider
    let loginURL: URL
    let cookieDomains: [String]
    let allowedHosts: [String]
    let usesDesktopUserAgent: Bool
    let readsQianqianLocalStorage: Bool

    static func spec(for provider: ThirdPartyProvider) -> Self? {
        switch provider {
        case .wy:
            return .init(
                provider: .wy,
                loginURL: URL(string: "https://music.163.com/m/login")!,
                cookieDomains: ["music.163.com", "y.music.163.com", "interface.music.163.com"],
                allowedHosts: ["music.163.com", "y.music.163.com", "interface.music.163.com", "163.com", "126.net", "127.net", "netease.com", "open.weixin.qq.com", "graph.qq.com", "accounts.qq.com", "ptlogin2.qq.com", "api.weibo.com", "login.sina.com.cn"],
                usesDesktopUserAgent: false,
                readsQianqianLocalStorage: false
            )
        case .qq:
            return .init(
                provider: .qq,
                loginURL: URL(string: "https://y.qq.com/")!,
                cookieDomains: ["y.qq.com", "c.y.qq.com", "u.y.qq.com"],
                allowedHosts: ["y.qq.com", "c.y.qq.com", "u.y.qq.com", "i.y.qq.com", "graph.qq.com", "open.weixin.qq.com", "accounts.qq.com", "ptlogin2.qq.com", "wx.qq.com", "res.wx.qq.com"],
                usesDesktopUserAgent: true,
                readsQianqianLocalStorage: false
            )
        case .migu:
            return .init(
                provider: .migu,
                loginURL: URL(string: "https://music.migu.cn/")!,
                cookieDomains: ["music.migu.cn", "m.music.migu.cn", "passport.migu.cn"],
                allowedHosts: ["music.migu.cn", "m.music.migu.cn", "passport.migu.cn", "migu.cn", "10086.cn", "cmvideo.cn", "cmpassport.com", "open.weixin.qq.com", "graph.qq.com", "accounts.qq.com", "ptlogin2.qq.com", "api.weibo.com", "login.sina.com.cn"],
                usesDesktopUserAgent: true,
                readsQianqianLocalStorage: false
            )
        case .fivesing:
            return .init(
                provider: .fivesing,
                loginURL: URL(string: "https://5sing.kugou.com/")!,
                cookieDomains: ["5sing.kugou.com", "login.kugou.com", "kugou.com"],
                allowedHosts: ["5sing.kugou.com", "login.kugou.com", "kugou.com", "user.kugou.com", "open.weixin.qq.com", "graph.qq.com", "accounts.qq.com", "ptlogin2.qq.com", "api.weibo.com", "login.sina.com.cn"],
                usesDesktopUserAgent: true,
                readsQianqianLocalStorage: false
            )
        case .qianqian:
            return .init(
                provider: .qianqian,
                loginURL: URL(string: "https://music.91q.com/")!,
                cookieDomains: ["music.91q.com", "91q.com", "passport.91q.com", "taihe.com", "music.taihe.com"],
                allowedHosts: ["music.91q.com", "91q.com", "passport.91q.com", "taihe.com", "music.taihe.com", "open.weixin.qq.com", "graph.qq.com", "accounts.qq.com", "ptlogin2.qq.com", "api.weibo.com", "login.sina.com.cn"],
                usesDesktopUserAgent: true,
                readsQianqianLocalStorage: true
            )
        default:
            return nil
        }
    }

    func permits(url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased(), scheme == "https",
              url.user == nil, url.password == nil,
              let host = url.host?.lowercased() else { return false }
        if let port = url.port, port != 443 { return false }
        return allowedHosts.contains { host == $0 || host.hasSuffix(".\($0)") }
    }

    func isTargetOrigin(url: URL) -> Bool {
        guard permits(url: url), let host = url.host?.lowercased() else { return false }
        switch provider {
        case .wy:
            return host == "163.com" || host.hasSuffix(".163.com")
        case .qq:
            return host == "y.qq.com" || host.hasSuffix(".y.qq.com")
        case .migu:
            return host == "migu.cn" || host.hasSuffix(".migu.cn")
        case .fivesing:
            return host == "5sing.kugou.com" || host.hasSuffix(".5sing.kugou.com")
                || host == "kugou.com" || host.hasSuffix(".kugou.com")
        case .qianqian:
            return host == "91q.com" || host.hasSuffix(".91q.com")
                || host == "taihe.com" || host.hasSuffix(".taihe.com")
        default:
            return false
        }
    }

    func matchesCookieDomain(_ domain: String) -> Bool {
        let normalized = domain.lowercased().trimmingCharacters(in: CharacterSet(charactersIn: "."))
        return cookieDomains.contains { target in
            normalized == target || normalized.hasSuffix(".\(target)") || target.hasSuffix(".\(normalized)")
        }
    }

    static func validateWebOnlyCookie(provider: ThirdPartyProvider, cookieMap: [String: String], localStorage: [String: String]) -> (cookie: String, userID: String?)? {
        var merged = cookieMap
        for (k, v) in localStorage where !v.isEmpty && merged[k] == nil {
            merged[k] = v
        }
        func nonZero(_ key: String) -> String? {
            guard let v = merged[key]?.trimmingCharacters(in: .whitespacesAndNewlines),
                  ThirdPartyCookiePolicy.isMeaningfulValue(v), v != "0" else { return nil }
            return v
        }
        let valid: Bool
        let uid: String?
        switch provider {
        case .migu:
            uid = nonZero("migu_music_uid") ?? nonZero("migu_uid") ?? nonZero("userid") ?? nonZero("uid")
            valid = uid != nil || merged["migu_music_status"] == "1" || nonZero("migu_music_sid") != nil || nonZero("SESSION") != nil
        case .fivesing:
            uid = nonZero("userid") ?? nonZero("5sing_uid") ?? nonZero("uid")
            valid = nonZero("5sing_auth") != nil || uid != nil
        case .qianqian:
            uid = nonZero("uid") ?? nonZero("userid") ?? nonZero("passport_uid")
            valid = nonZero("access_token") != nil || nonZero("token") != nil || nonZero("BDUSS") != nil || uid != nil
        default:
            return nil
        }
        guard valid else { return nil }
        let formatted = ThirdPartyCookiePolicy.formatCookie(merged.sorted { $0.key < $1.key })
        guard !formatted.isEmpty, formatted.utf8.count <= 65_536 else { return nil }
        return (formatted, uid)
    }
}
