import Foundation

/// 网易云（WY）与 QQ 音乐网关代理登录客户端（沿用 `GatewaySigner` v2 签名）。
/// 对齐 Android `ProxySourceLoginProtocol` / `PrivateProxyLoginTransport` / `UnifiedLoginEngine`。
final class ThirdPartyProxyAuthClient {
    private static let maxResponseBytes = 1024 * 1024
    private static let maxQRImageLength = 350_000
    private static let maxSMSAttempts = 5

    private let gateway: MusicGatewayClient
    private var wyCookieJar: [String: String] = [:]
    private var smsAttempts = 0

    init(gateway: MusicGatewayClient) {
        self.gateway = gateway
    }

    func resetSession() {
        wyCookieJar.removeAll()
        smsAttempts = 0
    }

    // MARK: - 网易云（WY）

    func startWYQR() async throws -> ThirdPartyQRStart {
        resetSession()
        let config = try await gateway.configuration()
        guard let base = gateway.sourceBaseURL(.wy, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("网易云网关暂不可用")
        }
        let keyData = try await sendWY(.get, base: base, path: "login/qr/key", query: [], body: nil, config: config)
        let keyRoot = try await APIResponseDecoder.object(from: keyData, maxBytes: Self.maxResponseBytes)
        guard keyRoot["code"]?.integer == 200,
              let nested = keyRoot["data"]?.objectValue,
              let unikey = nested["unikey"]?.text,
              unikey.count <= 512 else {
            throw ThirdPartyAuthError.protocolError("获取网易云二维码 key 失败")
        }
        let createData = try await sendWY(
            .get, base: base, path: "login/qr/create",
            query: [.init(name: "key", value: unikey), .init(name: "qrimg", value: "true")],
            body: nil, config: config
        )
        let createRoot = try await APIResponseDecoder.object(from: createData, maxBytes: Self.maxResponseBytes)
        guard createRoot["code"]?.integer == 200 else {
            throw ThirdPartyAuthError.protocolError("创建网易云登录二维码失败")
        }
        let info = createRoot["data"]?.objectValue
        let qrImg = try validateQRImage(info?["qrimg"]?.text)
        let qrURL = info?["qrurl"]?.text.flatMap { $0.hasPrefix("https://") ? $0 : nil }
        return ThirdPartyQRStart(
            upstreamKey: unikey,
            qrPayloadURL: qrURL,
            qrImageBase64: qrImg,
            expiresAt: .now.addingTimeInterval(180)
        )
    }

    func pollWYQR(key: String) async throws -> ThirdPartyQRPollOutcome {
        let config = try await gateway.configuration()
        guard let base = gateway.sourceBaseURL(.wy, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("网易云网关暂不可用")
        }
        let data = try await sendWY(
            .get, base: base, path: "login/qr/check",
            query: [.init(name: "key", value: key)],
            body: nil, config: config
        )
        let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
        let code = root["code"]?.integer
        if code == 803 {
            let musicU = try mergeWYTerminalCookies(body: root)
            let authorized = ThirdPartyAuthorizedPayload(provider: .wy, cookie: "MUSIC_U=\(musicU)", profile: .init(), validity: .unchecked)
            return .authorized(authorized)
        }
        wyCookieJar.removeValue(forKey: "MUSIC_U")
        switch code {
        case 800: return .expired
        case 801: return .waitingScan
        case 802: return .waitingConfirm
        default:
            throw ThirdPartyAuthError.protocolError("扫码状态异常，请重试")
        }
    }

    func sendWYSMS(phone: String) async throws -> ThirdPartySMSSendOutcome {
        let clean = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.range(of: "^1\\d{10}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效的 11 位中国大陆手机号")
        }
        let config = try await gateway.configuration()
        guard let base = gateway.sourceBaseURL(.wy, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("网易云网关暂不可用")
        }
        let body = try NativeMusicCrypto.compactJSONData(["phone": clean, "ctcode": "86"])
        let data = try await sendWY(.post, base: base, path: "captcha/sent", query: [], body: body, config: config)
        let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
        if root["code"]?.integer == 200 {
            smsAttempts = 0
            return .sent(maskedMobile: "\(clean.prefix(3))****\(clean.suffix(4))", cooldownUntil: .now.addingTimeInterval(60))
        }
        return .riskControl("网易云短信触发风控或发送受限，请改用扫码或网页登录")
    }

    func verifyWYSMS(phone: String, code: String) async throws -> ThirdPartySMSVerifyOutcome {
        let cleanPhone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanCode = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard cleanPhone.range(of: "^1\\d{10}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效的 11 位中国大陆手机号")
        }
        guard cleanCode.range(of: "^\\d{4,8}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效验证码")
        }
        guard smsAttempts < Self.maxSMSAttempts else {
            throw ThirdPartyAuthError.protocolError("验证码尝试次数过多，请重新开始")
        }
        let jarSnapshot = wyCookieJar
        smsAttempts += 1
        do {
            let config = try await gateway.configuration()
            guard let base = gateway.sourceBaseURL(.wy, snapshot: config) else {
                throw ThirdPartyAuthError.gatewayUnavailable("网易云网关暂不可用")
            }
            let body = try NativeMusicCrypto.compactJSONData(["phone": cleanPhone, "countrycode": "86", "captcha": cleanCode])
            let data = try await sendWY(.post, base: base, path: "login/cellphone", query: [], body: body, config: config)
            let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
            guard root["code"]?.integer == 200 else {
                throw ThirdPartyAuthError.protocolError("验证码错误或已失效")
            }
            let musicU = try mergeWYTerminalCookies(body: root)
            let authorized = ThirdPartyAuthorizedPayload(provider: .wy, cookie: "MUSIC_U=\(musicU)", profile: .init(), validity: .unchecked)
            // 授权凭据交给统一校验器；失败重试仍计入当前短信会话。
            wyCookieJar = jarSnapshot
            return .authorized(authorized)
        } catch {
            wyCookieJar = jarSnapshot
            if smsAttempts >= Self.maxSMSAttempts {
                throw ThirdPartyAuthError.protocolError("验证码尝试次数过多，请重新开始")
            }
            throw error
        }
    }

    // MARK: - QQ 音乐

    func startQQQR() async throws -> ThirdPartyQRStart {
        let config = try await gateway.configuration()
        guard let base = gateway.sourceBaseURL(.qq, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐网关暂不可用")
        }
        let url = try gateway.buildURL(base: base, path: "qq/login/qrcode/qq", query: [])
        let (data, http) = try await gateway.sendSigned(.get, url: url, snapshot: config)
        try validateHTTPResponse(data: data, http: http)
        let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
        guard root["code"]?.integer == 0,
              let payload = root["data"]?.objectValue,
              let identifier = payload["identifier"]?.text,
              identifier.count <= 512 else {
            throw ThirdPartyAuthError.protocolError("获取 QQ 音乐二维码失败，请稍后重试")
        }
        let img = try validateQRImage(payload["img"]?.text)
        return ThirdPartyQRStart(
            upstreamKey: identifier,
            qrPayloadURL: nil,
            qrImageBase64: img,
            expiresAt: .now.addingTimeInterval(180)
        )
    }

    func pollQQQR(identifier: String) async throws -> ThirdPartyQRPollOutcome {
        let config = try await gateway.configuration()
        guard let base = gateway.sourceBaseURL(.qq, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐网关暂不可用")
        }
        let url = try gateway.buildURL(base: base, path: "qq/login/qrcode/qq/status", query: [.init(name: "identifier", value: identifier)])
        let (data, http) = try await gateway.sendSigned(.get, url: url, snapshot: config)
        try validateHTTPResponse(data: data, http: http)
        let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
        guard root["code"]?.integer == 0 else {
            throw ThirdPartyAuthError.protocolError("查询扫码状态失败")
        }
        guard let payload = root["data"]?.objectValue,
              let event = payload["event"]?.integer else {
            throw ThirdPartyAuthError.protocolError("未知扫码状态，请重新获取二维码")
        }
        if event == 0 && (payload["done"]?.boolValue) == true {
            guard let cred = payload["credential"]?.objectValue,
                  let normalized = ThirdPartyCookiePolicy.serializeQQCredential(from: cred) else {
                throw ThirdPartyAuthError.protocolError("缺少 QQ 授权凭据")
            }
            return .authorized(.init(
                provider: .qq,
                cookie: normalized.cookie,
                profile: .init(userID: normalized.userID, loginType: normalized.loginType),
                validity: .unchecked
            ))
        }
        switch event {
        case 1: return .waitingScan
        case 2: return .waitingConfirm
        case 3: return .expired
        case 4: return .rejected("已在手机端取消授权")
        default:
            throw ThirdPartyAuthError.protocolError("未知扫码状态，请重新获取二维码")
        }
    }

    func sendQQSMS(phone: String) async throws -> ThirdPartySMSSendOutcome {
        let clean = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        guard clean.range(of: "^1\\d{10}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效的 11 位中国大陆手机号")
        }
        let config = try await gateway.configuration()
        guard let base = gateway.sourceBaseURL(.qq, snapshot: config) else {
            throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐网关暂不可用")
        }
        let url = try gateway.buildURL(
            base: base,
            path: "qq/login/phone/authcode",
            query: [.init(name: "phone", value: clean), .init(name: "country_code", value: "86")]
        )
        let (data, http) = try await gateway.sendSigned(.post, url: url, body: Data(), snapshot: config)
        try validateHTTPResponse(data: data, http: http)
        let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
        let payload = root["data"]?.objectValue
        let event = payload?["event"]?.integer ?? -1
        if root["code"]?.integer == 0 && event == 0 {
            smsAttempts = 0
            return .sent(maskedMobile: "\(clean.prefix(3))****\(clean.suffix(4))", cooldownUntil: .now.addingTimeInterval(60))
        }
        if event == 1 {
            return .riskControl("当前手机号需要官方额外滑块验证，请改用 QQ 扫码或网页登录")
        }
        if event == 2 {
            return .riskControl("验证码发送过于频繁，请稍后重试或改用扫码")
        }
        throw ThirdPartyAuthError.protocolError("获取验证码失败，请重试")
    }

    func verifyQQSMS(phone: String, code: String) async throws -> ThirdPartySMSVerifyOutcome {
        let cleanPhone = phone.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanCode = code.trimmingCharacters(in: .whitespacesAndNewlines)
        guard cleanPhone.range(of: "^1\\d{10}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效的 11 位中国大陆手机号")
        }
        guard cleanCode.range(of: "^\\d{4,8}$", options: .regularExpression) != nil else {
            throw ThirdPartyAuthError.invalidInput("请输入有效验证码")
        }
        guard smsAttempts < Self.maxSMSAttempts else {
            throw ThirdPartyAuthError.protocolError("验证码尝试次数过多，请重新开始")
        }
        smsAttempts += 1
        do {
            let config = try await gateway.configuration()
            guard let base = gateway.sourceBaseURL(.qq, snapshot: config) else {
                throw ThirdPartyAuthError.gatewayUnavailable("QQ 音乐网关暂不可用")
            }
            let url = try gateway.buildURL(
                base: base,
                path: "qq/login/phone/authorize",
                query: [.init(name: "phone", value: cleanPhone), .init(name: "auth_code", value: cleanCode)]
            )
            let (data, http) = try await gateway.sendSigned(.post, url: url, body: Data(), snapshot: config)
            try validateHTTPResponse(data: data, http: http)
            let root = try await APIResponseDecoder.object(from: data, maxBytes: Self.maxResponseBytes)
            guard root["code"]?.integer == 0 else {
                throw ThirdPartyAuthError.protocolError("QQ 短信验证码错误或已失效")
            }
            guard let cred = root["data"]?.objectValue,
                  let normalized = ThirdPartyCookiePolicy.serializeQQCredential(from: cred) else {
                throw ThirdPartyAuthError.protocolError("缺少 QQ 授权凭据")
            }
            return .authorized(.init(
                provider: .qq,
                cookie: normalized.cookie,
                profile: .init(userID: normalized.userID, loginType: normalized.loginType),
                validity: .unchecked
            ))
        } catch {
            if smsAttempts >= Self.maxSMSAttempts {
                throw ThirdPartyAuthError.protocolError("验证码尝试次数过多，请重新开始")
            }
            throw error
        }
    }

    // MARK: - 内部辅助

    private func sendWY(
        _ method: HTTPMethod,
        base: URL,
        path: String,
        query: [URLQueryItem],
        body: Data?,
        config: GatewayBootstrap
    ) async throws -> Data {
        var items = query
        items.append(.init(name: "timestamp", value: String(Int64(Date().timeIntervalSince1970 * 1000))))
        items.append(.init(name: "pisa_login_nonce", value: UUID().uuidString.lowercased()))
        let url = try gateway.buildURL(base: base, path: path, query: items)
        var headers: [String: String] = [:]
        if !wyCookieJar.isEmpty {
            headers["Cookie"] = ThirdPartyCookiePolicy.formatCookie(wyCookieJar.sorted { $0.key < $1.key })
        }
        let (data, http) = try await gateway.sendSigned(method, url: url, body: body, extraHeaders: headers, snapshot: config)
        try validateHTTPResponse(data: data, http: http)
        absorbSetCookie(from: http, url: http.url ?? url)
        return data
    }

    private func validateHTTPResponse(data: Data, http: HTTPURLResponse) throws {
        if (300...399).contains(http.statusCode) {
            throw ThirdPartyAuthError.protocolError("不允许非预期跳转")
        }
        if http.statusCode == 401 || http.statusCode == 403 {
            throw ThirdPartyAuthError.gatewayUnavailable("网关鉴权失败或拒绝访问")
        }
        guard (200...299).contains(http.statusCode) else {
            throw ThirdPartyAuthError.network("上游请求失败（HTTP \(http.statusCode)）")
        }
        guard data.count <= Self.maxResponseBytes else {
            throw ThirdPartyAuthError.protocolError("响应体超出大小限制")
        }
    }

    private func absorbSetCookie(from response: HTTPURLResponse, url: URL) {
        var stringHeaders: [String: String] = [:]
        for (key, value) in response.allHeaderFields {
            if let k = key as? String, let v = value as? String {
                stringHeaders[k] = v
            }
        }
        let parsed = HTTPCookie.cookies(withResponseHeaderFields: stringHeaders, for: url)
        let now = Date()
        for cookie in parsed {
            guard ThirdPartyCookiePolicy.isValidCookieName(cookie.name) else { continue }
            let isExpired = cookie.expiresDate.map { $0 <= now } ?? false
            if isExpired || cookie.value.isEmpty {
                wyCookieJar.removeValue(forKey: cookie.name)
            } else if ThirdPartyCookiePolicy.isValidCookieValue(cookie.value) {
                wyCookieJar[cookie.name] = cookie.value
            }
        }
    }

    private func mergeWYTerminalCookies(body: [String: APIJSONValue]) throws -> String {
        if let raw = body["cookie"]?.text, !raw.isEmpty {
            for (k, v) in ThirdPartyCookiePolicy.parseCookie(raw) {
                if ThirdPartyCookiePolicy.matchesWYAllowlist(k),
                   wyCookieJar[k] == nil,
                   ThirdPartyCookiePolicy.isMeaningfulValue(v),
                   ThirdPartyCookiePolicy.isValidCookieValue(v) {
                    wyCookieJar[k] = v
                }
            }
        }
        guard let musicU = wyCookieJar["MUSIC_U"], ThirdPartyCookiePolicy.isMeaningfulValue(musicU) else {
            throw ThirdPartyAuthError.protocolError("未获取到有效的网易云登录凭据")
        }
        return musicU
    }

    private func validateQRImage(_ raw: String?) throws -> String {
        guard let value = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
              value.utf8.count <= Self.maxQRImageLength,
              ["data:image/png;base64,", "data:image/jpeg;base64,", "data:image/gif;base64,"].contains(where: { value.hasPrefix($0) }) else {
            throw ThirdPartyAuthError.protocolError("登录二维码图片格式无效")
        }
        return value
    }

}
