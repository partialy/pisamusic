import Foundation

/// 酷狗标准版（KG 1005/20489）与概念版（KL 3116/11440）官方直连登录客户端。
/// 与 Android `KgNativeLoginClient` / `KgNativeQrLogin` / `KgNativeSmsLogin` / `KgDeviceRegistration` 对齐。
nonisolated final class KGNativeAuthClient: @unchecked Sendable {
    private static let maxResponseBytes = 512 * 1024
    private static let keyAlphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
    private static let riskCodes: Set<Int> = [20028, 20029, 20030]
    private static let rateLimitKeywords = ["频繁", "稍后", "60秒", "60 秒", "上限", "次数"]

    private let session: URLSession
    private let delegate = NoRedirectDelegate()

    init() {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 15
        config.httpShouldSetCookies = false
        config.urlCache = nil
        session = URLSession(configuration: config, delegate: delegate, delegateQueue: nil)
    }

    static func newDeviceContext() -> KGAccountDeviceBinding {
        let guid = UUID().uuidString.lowercased()
        return KGAccountDeviceBinding(guid: guid, mid: NativeMusicCrypto.kgMid(guid: guid))
    }

    // MARK: - 扫码登录

    func startQR(profile: KGProtocolProfile, device: KGAccountDeviceBinding) async throws -> ThirdPartyQRStart {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var params = baseParams(profile: profile, device: device, nowMs: nowMs)
        params["appid"] = "1001"
        params["type"] = "1"
        params["plat"] = "4"
        params["srcappid"] = profile.srcAppID
        params["qrcode_txt"] = "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=\(profile.appID)&"
        params["signature"] = NativeMusicCrypto.kgSignWeb(params: params)

        let (data, _, _) = try await send(
            method: .get,
            origin: "https://login-user.kugou.com",
            path: "/v2/qrcode",
            params: params,
            body: nil,
            device: device,
            nowMs: nowMs,
            isPost: false
        )
        let root = try parseJSONObject(data)
        guard intField(root["status"]) == 1,
              (intField(root["error_code"]) ?? 0) == 0,
              let payload = root["data"] as? [String: Any],
              let qrKey = stringField(payload["qrcode"]),
              !qrKey.isEmpty,
              qrKey.count <= 1024,
              qrKey.utf8.allSatisfy({ $0 > 32 && $0 != 127 }) else {
            throw ThirdPartyAuthError.protocolError("获取酷狗二维码失败，请稍后重试")
        }
        let encoded = NativeMusicCrypto.percentEncodeRFC3986(qrKey)
        let qrURL = "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=\(encoded)"
        return ThirdPartyQRStart(
            upstreamKey: qrKey,
            qrPayloadURL: qrURL,
            qrImageBase64: nil,
            expiresAt: .now.addingTimeInterval(120)
        )
    }

    func pollQR(
        profile: KGProtocolProfile,
        device: KGAccountDeviceBinding,
        qrKey: String,
        vault: ThirdPartyVaultStore
    ) async throws -> ThirdPartyQRPollOutcome {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var params = baseParams(profile: profile, device: device, nowMs: nowMs)
        params["plat"] = "4"
        params["srcappid"] = profile.srcAppID
        params["qrcode"] = qrKey
        if let dev = device.dev, !dev.isEmpty { params["dev"] = dev }
        params["signature"] = NativeMusicCrypto.kgSignWeb(params: params)

        let (data, _, _) = try await send(
            method: .get,
            origin: "https://login-user.kugou.com",
            path: "/v2/get_userinfo_qrcode",
            params: params,
            body: nil,
            device: device,
            nowMs: nowMs,
            isPost: false
        )
        let root = try parseJSONObject(data)
        guard intField(root["status"]) == 1,
              (intField(root["error_code"]) ?? 0) == 0,
              let payload = root["data"] as? [String: Any],
              let status = intField(payload["status"]) else {
            return .waitingScan
        }
        switch status {
        case 0: return .expired
        case 1: return .waitingScan
        case 2: return .waitingConfirm
        case 4:
            guard let userID = stringField(payload["userid"]),
                  ThirdPartyCookiePolicy.isValidKGUid(userID),
                  let token = stringField(payload["token"]),
                  ThirdPartyCookiePolicy.isValidKGToken(token) else {
                return .waitingScan
            }
            let nickname = stringField(payload["nickname"])
            let extra = extractExtra(from: payload)
            let authorized = try await finalizeSession(
                profile: profile,
                device: device,
                userID: userID,
                token: token,
                nickname: nickname,
                extra: extra,
                vault: vault
            )
            return .authorized(authorized)
        default:
            return .waitingScan
        }
    }

    // MARK: - 手机号验证码登录

    func sendSMS(profile: KGProtocolProfile, device: KGAccountDeviceBinding, rawMobile: String) async throws -> ThirdPartySMSSendOutcome {
        let mobile = rawMobile.trimmingCharacters(in: .whitespacesAndNewlines)
        guard mobile.range(of: "^1[3-9][0-9]{9}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入正确的 11 位手机号")
        }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let body = try NativeMusicCrypto.compactJSONData(["businessid": 5, "mobile": mobile, "plat": 3])
        var params = baseParams(profile: profile, device: device, nowMs: nowMs)
        params["signature"] = NativeMusicCrypto.kgSignAndroid(params: params, body: body, profile: profile)

        let (data, _, ssaCode) = try await send(
            method: .post,
            origin: "https://gateway.kugou.com",
            path: "/v7/send_mobile_code",
            params: params,
            body: body,
            device: device,
            nowMs: nowMs,
            isPost: true,
            extraHeaders: ["x-router": "login.user.kugou.com"]
        )
        let root = try parseJSONObject(data)
        if isRiskControl(root: root, ssaCode: ssaCode) {
            return .riskControl("当前环境触发官方安全风控，请切换扫码登录")
        }
        let status = intField(root["status"]) ?? 0
        let errCode = intField(root["error_code"]) ?? 0
        if status != 1 || errCode != 0 {
            let msg = stringField(root["error_msg"]) ?? stringField(root["msg"]) ?? ""
            if Self.rateLimitKeywords.contains(where: { msg.contains($0) }) {
                throw ThirdPartyAuthError.protocolError("验证码发送过于频繁，请稍后再试")
            }
            throw ThirdPartyAuthError.protocolError("验证码发送失败，请稍后重试")
        }
        let masked = "\(mobile.prefix(3))****\(mobile.suffix(4))"
        return .sent(maskedMobile: masked, cooldownUntil: .now.addingTimeInterval(60))
    }

    func verifySMS(
        profile: KGProtocolProfile,
        device: KGAccountDeviceBinding,
        rawMobile: String,
        rawCode: String,
        selectedUserID: String?,
        vault: ThirdPartyVaultStore
    ) async throws -> ThirdPartySMSVerifyOutcome {
        let mobile = rawMobile.trimmingCharacters(in: .whitespacesAndNewlines)
        let code = rawCode.trimmingCharacters(in: .whitespacesAndNewlines)
        guard mobile.range(of: "^1[3-9][0-9]{9}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入正确的 11 位手机号")
        }
        guard code.range(of: "^[0-9]{4,8}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效的短信验证码")
        }
        if let selectedUserID, !ThirdPartyCookiePolicy.isValidKGUid(selectedUserID) {
            throw ThirdPartyAuthError.invalidInput("所选账号标识无效")
        }

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let tempKey = try NativeMusicCrypto.randomString(length: 16, alphabet: Self.keyAlphabet)
        let plainParams = try NativeMusicCrypto.compactJSONData(["mobile": mobile, "code": code])
        let encParams = try aesEncryptWithTempKey(plainParams, tempKey: tempKey)

        guard let rsaKey = NativeMusicCrypto.makeRSAPublicKey(spkiBase64: profile.rsaPublicKeySPKIBase64) else {
            throw APIError.encryption
        }
        let pkPlain = try NativeMusicCrypto.compactJSONData(["clienttime_ms": nowMs, "key": tempKey])
        let pkHex = NativeMusicCrypto.hexUpper(try NativeMusicCrypto.rsaEncryptNoPaddingRightZero(pkPlain, key: rsaKey))

        var bodyObj: [String: Any] = [
            "plat": 1,
            "support_multi": 1,
            "clienttime_ms": nowMs,
            "mobile": "\(mobile.prefix(2))*****\(mobile.suffix(1))",
            "key": NativeMusicCrypto.kgParamsKey(String(nowMs), profile: profile),
            "pk": pkHex,
            "params": encParams
        ]
        if profile.isLite {
            let mac = device.mac ?? ""
            let dev = device.dev ?? ""
            let t1 = NativeMusicCrypto.hexLower(try NativeMusicCrypto.aesCBC(
                Data("|\(nowMs)".utf8),
                key: Data(KGProtocolProfile.liteT1Key.utf8),
                iv: Data(KGProtocolProfile.liteT1IV.utf8)
            ))
            let t2 = NativeMusicCrypto.hexLower(try NativeMusicCrypto.aesCBC(
                Data("\(device.guid)|0f607264fc6318a92b9e13c65db7cd3c|\(mac)|\(dev)|\(nowMs)".utf8),
                key: Data(KGProtocolProfile.liteT2Key.utf8),
                iv: Data(KGProtocolProfile.liteT2IV.utf8)
            ))
            bodyObj["t1"] = t1
            bodyObj["t2"] = t2
            bodyObj["dfid"] = device.dfid.flatMap { $0.isEmpty ? nil : $0 } ?? "-"
            bodyObj["gitversion"] = "5f0b7c4"
            if !dev.isEmpty { bodyObj["dev"] = dev }
        } else {
            bodyObj["t1"] = 0
            bodyObj["t2"] = 0
            bodyObj["t3"] = "MCwwLDAsMCwwLDAsMCwwLDA="
        }
        if let selectedUserID, !selectedUserID.isEmpty {
            bodyObj["userid"] = selectedUserID
        }

        let body = try NativeMusicCrypto.compactJSONData(bodyObj)
        var params = baseParams(profile: profile, device: device, nowMs: nowMs)
        params["signature"] = NativeMusicCrypto.kgSignAndroid(params: params, body: body, profile: profile)

        let (data, _, ssaCode) = try await send(
            method: .post,
            origin: "https://loginserviceretry.kugou.com",
            path: "/v7/login_by_verifycode",
            params: params,
            body: body,
            device: device,
            nowMs: nowMs,
            isPost: true,
            extraHeaders: [
                "support-calm": "1",
                "User-Agent": "Android16-1070-11440-130-0-LOGIN-wifi"
            ]
        )
        let root = try parseJSONObject(data)
        if isRiskControl(root: root, ssaCode: ssaCode) {
            return .riskControl("当前环境触发官方安全风控，请切换扫码登录")
        }
        let errCode = intField(root["error_code"]) ?? 0
        let rawData = root["data"] as? [String: Any]
        if errCode == 34175 {
            let candidates = parseCandidates(rawData)
            if !candidates.isEmpty { return .selectAccount(candidates) }
            throw ThirdPartyAuthError.protocolError("该手机号绑定了多个酷狗账号，请使用扫码登录")
        }
        guard intField(root["status"]) == 1, errCode == 0, var merged = rawData else {
            throw ThirdPartyAuthError.protocolError("短信验证码错误或已失效，请重新验证")
        }
        if let secuHex = stringField(merged["secu_params"]),
           let decrypted = decryptSecuParams(secuHex, tempKey: tempKey) {
            if let dict = decrypted as? [String: Any] {
                for (k, v) in dict { merged[k] = v }
            } else if let tokenStr = decrypted as? String, !tokenStr.isEmpty {
                merged["token"] = tokenStr
            }
        }
        guard let userID = stringField(merged["userid"]),
              ThirdPartyCookiePolicy.isValidKGUid(userID),
              let token = stringField(merged["token"]),
              ThirdPartyCookiePolicy.isValidKGToken(token) else {
            throw ThirdPartyAuthError.protocolError("登录响应缺少有效凭据")
        }
        let authorized = try await finalizeSession(
            profile: profile,
            device: device,
            userID: userID,
            token: token,
            nickname: stringField(merged["nickname"]),
            extra: extractExtra(from: merged),
            vault: vault
        )
        return .authorized(authorized)
    }

    // MARK: - V3 设备注册（dfid）

    private func finalizeSession(
        profile: KGProtocolProfile,
        device: KGAccountDeviceBinding,
        userID: String,
        token: String,
        nickname: String?,
        extra: [String: String],
        vault: ThirdPartyVaultStore
    ) async throws -> ThirdPartyAuthorizedPayload {
        var binding = await MainActor.run { vault.loadKGBinding(profile: profile, userID: userID) } ?? device
        if !ThirdPartyCookiePolicy.isValidDFID(binding.dfid) {
            // 与 Android `KgDeviceRegistration.registerBinding` 一致：未绑定 dfid 时必须完成 V3 设备注册。
            let registered = try await registerDevice(profile: profile, device: binding, userID: userID, token: token)
            binding.dfid = registered
            let finalBinding = binding
            do {
                try await MainActor.run {
                    try vault.saveKGBinding(finalBinding, profile: profile, userID: userID)
                }
            } catch {
                throw ThirdPartyAuthError.protocolError("设备注册信息保存失败，请重试")
            }
        }
        let cookie = ThirdPartyCookiePolicy.buildSanitizedKGCookie(
            profile: profile,
            userID: userID,
            token: token,
            binding: binding,
            extra: extra
        )
        let vipType = extra["vip_type"].flatMap(Int.init)
        let profileData = ThirdPartyAccountProfile(
            userID: userID,
            username: nickname,
            nickname: nickname,
            avatarURL: nil,
            backgroundURL: nil,
            isVIP: nil,
            vipType: vipType,
            loginType: profile.sourceKey
        )
        return ThirdPartyAuthorizedPayload(
            provider: profile.isLite ? .kl : .kg,
            cookie: cookie,
            profile: profileData,
            validity: .unchecked
        )
    }

    private func registerDevice(
        profile: KGProtocolProfile,
        device: KGAccountDeviceBinding,
        userID: String,
        token: String
    ) async throws -> String {
        let key6 = try NativeMusicCrypto.randomString(length: 6, alphabet: Self.keyAlphabet)
        let hashHex = NativeMusicCrypto.md5Hex(key6)
        let aesKey = Data(hashHex.prefix(16).utf8)
        let aesIV = Data(hashHex.suffix(16).utf8)
        let facts = try NativeMusicCrypto.compactJSONData([
            "uuid": device.guid,
            "brand": "Apple",
            "manufacturer": "Apple",
            "device": "iOS",
            "availableRamSize": Int64(ProcessInfo.processInfo.physicalMemory)
        ])
        let encryptedBody = Data(try NativeMusicCrypto.aesCBC(facts, key: aesKey, iv: aesIV).base64EncodedString().utf8)
        guard let rsaKey = NativeMusicCrypto.makeRSAPublicKey(spkiBase64: profile.rsaPublicKeySPKIBase64) else {
            throw APIError.encryption
        }
        let pPlain = try NativeMusicCrypto.compactJSONData(["aes": key6, "uid": userID, "token": token])
        let pHex = NativeMusicCrypto.hexLower(try NativeMusicCrypto.rsaEncryptPKCS1(pPlain, key: rsaKey))

        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        var params = baseParams(profile: profile, device: device, nowMs: nowMs)
        params["dfid"] = "-"
        params["userid"] = userID
        params["token"] = token
        params["part"] = "1"
        params["platid"] = "1"
        params["p"] = pHex
        params["signature"] = NativeMusicCrypto.kgSignAndroid(params: params, body: encryptedBody, profile: profile)

        let url = try buildEncodedURL(origin: "https://userservice.kugou.com", path: "/risk/v3/r_register_dev", params: params)
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.httpBody = encryptedBody
        request.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        request.setValue("-", forHTTPHeaderField: "dfid")
        request.setValue(device.mid, forHTTPHeaderField: "mid")
        request.setValue(String(nowMs / 1000), forHTTPHeaderField: "clienttime")
        request.setValue("no-store", forHTTPHeaderField: "Cache-Control")

        let (data, _) = try await perform(request)
        guard let decrypted = try? NativeMusicCrypto.aesCBC(data, key: aesKey, iv: aesIV, decrypt: true),
              let root = try? parseJSONObject(decrypted),
              intField(root["status"]) == 1,
              (intField(root["error_code"]) ?? 0) == 0,
              let nested = root["data"] as? [String: Any],
              let dfid = stringField(nested["dfid"]),
              ThirdPartyCookiePolicy.isValidDFID(dfid) else {
            throw ThirdPartyAuthError.protocolError("设备注册未确认，请稍后重试")
        }
        return dfid
    }

    // MARK: - 内部请求与加解密辅助

    private func buildEncodedURL(origin: String, path: String, params: [String: String]) throws -> URL {
        guard var components = URLComponents(string: origin + path) else {
            throw APIError.invalidRequest
        }
        let encodedQuery = params
            .sorted { $0.key < $1.key }
            .map { "\(NativeMusicCrypto.percentEncodeRFC3986($0.key))=\(NativeMusicCrypto.percentEncodeRFC3986($0.value))" }
            .joined(separator: "&")
        components.percentEncodedQuery = encodedQuery.isEmpty ? nil : encodedQuery
        guard let url = components.url else { throw APIError.invalidRequest }
        return url
    }

    private func baseParams(profile: KGProtocolProfile, device: KGAccountDeviceBinding, nowMs: Int64) -> [String: String] {
        [
            "dfid": device.dfid.flatMap { $0.isEmpty ? nil : $0 } ?? "-",
            "mid": device.mid,
            "uuid": "-",
            "appid": profile.appID,
            "clientver": profile.clientVer,
            "clienttime": String(nowMs / 1000)
        ]
    }

    private func send(
        method: HTTPMethod,
        origin: String,
        path: String,
        params: [String: String],
        body: Data?,
        device: KGAccountDeviceBinding,
        nowMs: Int64,
        isPost: Bool,
        extraHeaders: [String: String] = [:]
    ) async throws -> (Data, HTTPURLResponse, String?) {
        let url = try buildEncodedURL(origin: origin, path: path, params: params)
        var request = URLRequest(url: url)
        request.httpMethod = method.rawValue
        request.httpBody = body
        let dfid = device.dfid.flatMap { $0.isEmpty ? nil : $0 } ?? "-"
        request.setValue(dfid, forHTTPHeaderField: "dfid")
        request.setValue(device.mid, forHTTPHeaderField: "mid")
        request.setValue(String(nowMs / 1000), forHTTPHeaderField: "clienttime")
        request.setValue("no-store", forHTTPHeaderField: "Cache-Control")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if isPost {
            request.setValue("application/json; charset=utf-8", forHTTPHeaderField: "Content-Type")
            request.setValue("1", forHTTPHeaderField: "kg-rc")
            request.setValue("5d816a0", forHTTPHeaderField: "kg-thash")
            request.setValue("1", forHTTPHeaderField: "kg-rec")
            request.setValue("B9EDA08A64250DEFFBCADDEE00F8F25F", forHTTPHeaderField: "kg-rf")
        }
        for (key, value) in extraHeaders {
            request.setValue(value, forHTTPHeaderField: key)
        }
        let (data, http) = try await perform(request)
        let ssaCode = http.value(forHTTPHeaderField: "ssa-code")?.trimmingCharacters(in: .whitespacesAndNewlines)
        return (data, http, ssaCode?.isEmpty == false ? ssaCode : nil)
    }

    private func perform(_ request: URLRequest) async throws -> (Data, HTTPURLResponse) {
        let (data, response): (Data, URLResponse)
        do {
            (data, response) = try await session.data(for: request)
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            throw ThirdPartyAuthError.network("网络异常，请稍后重试")
        }
        guard let http = response as? HTTPURLResponse else {
            throw ThirdPartyAuthError.protocolError("酷狗服务响应无效")
        }
        if (300...399).contains(http.statusCode) {
            throw ThirdPartyAuthError.protocolError("不允许非预期跳转")
        }
        guard (200...299).contains(http.statusCode) else {
            throw ThirdPartyAuthError.network("酷狗服务请求失败（HTTP \(http.statusCode)）")
        }
        guard data.count <= Self.maxResponseBytes else {
            throw ThirdPartyAuthError.protocolError("酷狗响应体过大")
        }
        return (data, http)
    }

    private func aesEncryptWithTempKey(_ plain: Data, tempKey: String) throws -> String {
        let keyHex = NativeMusicCrypto.md5Hex(tempKey)
        let ivHex = String(keyHex.suffix(16))
        let encrypted = try NativeMusicCrypto.aesCBC(plain, key: Data(keyHex.utf8), iv: Data(ivHex.utf8))
        return NativeMusicCrypto.hexLower(encrypted)
    }

    private func decryptSecuParams(_ hexCipher: String, tempKey: String) -> Any? {
        guard let data = NativeMusicCrypto.hexDecode(hexCipher) else { return nil }
        let keyHex = NativeMusicCrypto.md5Hex(tempKey)
        let ivHex = String(keyHex.suffix(16))
        guard let plain = try? NativeMusicCrypto.aesCBC(data, key: Data(keyHex.utf8), iv: Data(ivHex.utf8), decrypt: true) else {
            return nil
        }
        return try? JSONSerialization.jsonObject(with: plain, options: [.fragmentsAllowed])
    }

    private func parseJSONObject(_ data: Data) throws -> [String: Any] {
        guard let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw ThirdPartyAuthError.protocolError("酷狗返回格式异常")
        }
        return object
    }

    private func isRiskControl(root: [String: Any], ssaCode: String?) -> Bool {
        if let ssaCode, !ssaCode.isEmpty { return true }
        if let code = intField(root["error_code"]), Self.riskCodes.contains(code) { return true }
        let msg = (stringField(root["error_msg"]) ?? "") + (stringField(root["msg"]) ?? "")
        return ["滑块", "安全验证", "图形", "验证码校验", "风控"].contains { msg.contains($0) }
    }

    private func parseCandidates(_ data: [String: Any]?) -> [ThirdPartySMSCandidate] {
        guard let data else { return [] }
        let rawList = (data["userid_list"] as? [Any])
            ?? (data["list"] as? [Any])
            ?? (data["accounts"] as? [Any])
            ?? (data["users"] as? [Any])
            ?? []
        var seen = Set<String>()
        var results: [ThirdPartySMSCandidate] = []
        for item in rawList {
            let uid: String?
            let nick: String?
            if let str = item as? String {
                uid = str.trimmingCharacters(in: .whitespacesAndNewlines)
                nick = nil
            } else if let num = item as? NSNumber {
                uid = num.stringValue
                nick = nil
            } else if let row = item as? [String: Any] {
                uid = stringField(row["userid"]) ?? stringField(row["id"])
                nick = stringField(row["nickname"]) ?? stringField(row["username"])
            } else {
                continue
            }
            guard let uid, ThirdPartyCookiePolicy.isValidKGUid(uid), seen.insert(uid).inserted else { continue }
            results.append(ThirdPartySMSCandidate(userid: uid, nickname: nick ?? "酷狗用户 \(uid.suffix(4))"))
        }
        return results
    }

    private func extractExtra(from payload: [String: Any]) -> [String: String] {
        var extra: [String: String] = [:]
        for key in ["vip_type", "vip_token", "t1"] {
            if let value = stringField(payload[key]), !value.isEmpty {
                extra[key] = value
            }
        }
        return extra
    }

    private func stringField(_ value: Any?) -> String? {
        if let str = value as? String {
            let trimmed = str.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        if let num = value as? NSNumber { return num.stringValue }
        return nil
    }

    private func intField(_ value: Any?) -> Int? {
        if let num = value as? NSNumber { return num.intValue }
        if let str = value as? String { return Int(str.trimmingCharacters(in: .whitespacesAndNewlines)) }
        return nil
    }

    private nonisolated final class NoRedirectDelegate: NSObject, URLSessionTaskDelegate {
        func urlSession(
            _ session: URLSession,
            task: URLSessionTask,
            willPerformHTTPRedirection response: HTTPURLResponse,
            newRequest request: URLRequest,
            completionHandler: @escaping (URLRequest?) -> Void
        ) {
            completionHandler(nil)
        }
    }
}
