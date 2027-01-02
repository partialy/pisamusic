import Foundation

nonisolated enum ThirdPartyProvider: String, CaseIterable, Identifiable, Codable, Sendable {
    case kg = "KG"
    case wy = "WY"
    case kl = "KL"
    case qq = "QQ"
    case migu = "M"
    case fivesing = "5"
    case qianqian = "千"

    var id: Self { self }

    var title: String { musicSource.fullLabel }

    var sourceKey: String {
        switch self {
        case .kg: "kg"
        case .wy: "wy"
        case .kl: "kg-lite"
        case .qq: "qq"
        case .migu: "migu"
        case .fivesing: "fivesing"
        case .qianqian: "qianqian"
        }
    }

    var musicSource: MusicSource {
        switch self {
        case .kg: .kg
        case .wy: .wy
        case .kl: .kgLite
        case .qq: .qq
        case .migu: .migu
        case .fivesing: .fivesing
        case .qianqian: .qianqian
        }
    }

    var kgProfile: KGProtocolProfile? {
        switch self {
        case .kg: .kg
        case .kl: .kl
        default: nil
        }
    }

    /// KG / WY / KL / QQ 为支持校验与资料解析的核心平台。
    var isCorePlatform: Bool {
        self == .kg || self == .wy || self == .kl || self == .qq
    }

    /// 咪咕 / 5sing / 千千仅支持网页登录抓 Cookie 保存，不在管理页在线校验。
    var isWebOnlyPlatform: Bool {
        !isCorePlatform
    }

    /// 与 Android 存储策略一致：QQ / 咪咕 / 5sing / 千千按系统账号隔离，KG / WY / KL 为设备全局。
    var isAccountScoped: Bool {
        self == .qq || isWebOnlyPlatform
    }

    /// KL 不参与自动续期。
    var supportsAutoRefresh: Bool {
        self == .kg || self == .wy || self == .qq
    }

    var supportsPlaylistImport: Bool {
        self == .kg || self == .wy || self == .qq
    }

    var loginNotice: String {
        switch self {
        case .kg, .kl:
            "登录是有限流的，建议24h内少于3次，优先使用手机号登录，更加稳定，支持多账号选择"
        case .wy:
            "登录是有限流的，建议24h内少于3次，若扫码登录、手机号登录无法使用，请使用网页登录，并在登录后点击右上角「导入COOKIE」"
        case .qq:
            "登录是有限流的，建议24h内少于3次，若扫码登录（需用QQ扫）、手机号登录无法使用或需要微信登录，请使用网页登录（支持QQ、微信），并在登录后点击右上角「导入COOKIE」"
        default:
            "请在网页中完成登录，然后点击右上角「导入COOKIE」保存凭据"
        }
    }
}

nonisolated enum ThirdPartyValidity: String, Codable, Sendable {
    case valid = "有效"
    case expired = "过期"
    case unchecked = "未校验"
}

nonisolated struct ThirdPartyAccountProfile: Codable, Equatable, Sendable {
    var userID: String?
    var username: String?
    var nickname: String?
    var avatarURL: String?
    var backgroundURL: String?
    var isVIP: Bool?
    var vipType: Int?
    var loginType: String?
}

nonisolated struct ThirdPartyStoredSession: Codable, Equatable, Sendable {
    let provider: ThirdPartyProvider
    var cookie: String
    var profile: ThirdPartyAccountProfile
    var validity: ThirdPartyValidity
    var cookieFingerprint: String
    var updatedAt: Date
    var validatedAt: Date?
    var nextRefreshAt: Date?
    var revision: Int
}

nonisolated struct ThirdPartyAccount: Equatable, Sendable {
    let nickname: String
    var avatarURL: URL? = nil
    var validity: ThirdPartyValidity
    let isVIP: Bool?
    var isWebOnly: Bool = false

    var statusText: String {
        if isWebOnly { return "凭据已保存，待校验" }
        switch validity {
        case .valid:
            return isVIP == nil ? "会员状态待确认" : "有效"
        case .expired:
            return "过期"
        case .unchecked:
            return "未校验"
        }
    }
}

nonisolated struct KGAccountDeviceBinding: Codable, Equatable, Sendable {
    let guid: String
    let mid: String
    var dfid: String?
    var dev: String?
    var mac: String?
}

nonisolated struct ThirdPartySMSCandidate: Identifiable, Equatable, Sendable {
    let userid: String
    let nickname: String
    var id: String { userid }
}

nonisolated struct ThirdPartyQRStart: Sendable {
    let renderID = UUID()
    let upstreamKey: String
    let qrPayloadURL: String?
    let qrImageBase64: String?
    let expiresAt: Date
}

nonisolated struct ThirdPartyAuthorizedPayload: Sendable {
    let provider: ThirdPartyProvider
    let cookie: String
    let profile: ThirdPartyAccountProfile
    let validity: ThirdPartyValidity
}

nonisolated enum ThirdPartyQRPollOutcome: Sendable {
    case waitingScan
    case waitingConfirm
    case expired
    case rejected(String)
    case authorized(ThirdPartyAuthorizedPayload)
}

nonisolated enum ThirdPartySMSSendOutcome: Sendable {
    case sent(maskedMobile: String, cooldownUntil: Date)
    case riskControl(String)
}

nonisolated enum ThirdPartySMSVerifyOutcome: Sendable {
    case authorized(ThirdPartyAuthorizedPayload)
    case selectAccount([ThirdPartySMSCandidate])
    case riskControl(String)
}

nonisolated enum ThirdPartyAuthError: LocalizedError, Sendable {
    case invalidInput(String)
    case network(String)
    case expired(String)
    case protocolError(String)
    case gatewayUnavailable(String)

    var errorDescription: String? {
        switch self {
        case .invalidInput(let msg), .network(let msg), .expired(let msg), .protocolError(let msg), .gatewayUnavailable(let msg):
            msg
        }
    }
}
