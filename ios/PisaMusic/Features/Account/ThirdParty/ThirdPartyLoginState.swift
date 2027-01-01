import Foundation

enum ThirdPartyLoginMethod: String, Identifiable {
    case qr = "扫码登录"
    case sms = "手机号登录"
    case web = "网页登录"
    case klAuto = "KLAUTO"

    var id: Self { self }
}

struct ThirdPartyLoginRequest: Identifiable {
    let provider: ThirdPartyProvider
    var method: ThirdPartyLoginMethod?

    var id: ThirdPartyProvider { provider }
}

/// 三方登录模拟会话，扫码/验证码只在表单内存中存在。
struct ThirdPartyLoginState {
    enum QRStage {
        case idle, waiting, scanned
    }

    let provider: ThirdPartyProvider
    private(set) var method: ThirdPartyLoginMethod
    private(set) var qrStage: QRStage = .idle
    private(set) var qrToken: UUID?
    var sms = ThirdPartySMSPreviewState()

    init(provider: ThirdPartyProvider, method: ThirdPartyLoginMethod? = nil) {
        self.provider = provider
        let supportsQR = provider == .kg || provider == .wy || provider == .kl || provider == .qq
        self.method = method ?? (supportsQR ? .qr : .web)
    }

    var nativeMethods: [ThirdPartyLoginMethod] {
        switch provider {
        case .kg, .wy, .kl, .qq: [.qr, .sms]
        default: []
        }
    }

    var fallbackMethod: ThirdPartyLoginMethod? {
        switch provider {
        case .wy, .qq: .web
        case .kl: .klAuto
        default: nil
        }
    }

    var qrPayload: String? {
        qrToken.map { "PISAMUSIC-MOCK-LOGIN:\(provider.rawValue):\($0.uuidString)" }
    }

    mutating func switchMethod(_ next: ThirdPartyLoginMethod) {
        guard method != next else { return }
        method = next
        qrStage = .idle
        qrToken = nil
        sms = ThirdPartySMSPreviewState()
    }

    mutating func generateQR() {
        guard method == .qr else { return }
        qrStage = .waiting
        qrToken = UUID()
    }

    mutating func simulateScan() {
        guard method == .qr, qrStage == .waiting else { return }
        qrStage = .scanned
    }

    mutating func submitSMS() -> Bool {
        guard method == .sms else { return false }
        return sms.submit()
    }
}

/// 三方登录暂时使用独立模拟表单，避免与真实系统账号验证码混用。
struct ThirdPartySMSPreviewState {
    var identifier = ""
    var code = ""
    private(set) var message: AccountAuthState.Message?
    private var issuedAt: Date?
    private var issuedContact: String?

    mutating func contactChanged() {
        if issuedContact != identifier {
            issuedAt = nil
            issuedContact = nil
            code = ""
            message = nil
        }
    }

    func remainingSeconds(at date: Date) -> Int {
        guard let issuedAt, issuedContact == identifier else { return 0 }
        return max(0, Int(ceil(60 - date.timeIntervalSince(issuedAt))))
    }

    mutating func sendCode() {
        guard remainingSeconds(at: .now) == 0 else { return }
        guard identifier.range(of: "^1[0-9]{10}$", options: .regularExpression) != nil else {
            message = .init(text: "请输入有效的手机号。", isError: true)
            return
        }
        issuedAt = .now
        issuedContact = identifier
        code = ""
        message = .init(text: "模拟验证码：123456（未发送短信）", isError: false)
    }

    mutating func submit() -> Bool {
        guard let issuedAt, issuedContact == identifier, Date().timeIntervalSince(issuedAt) < 300 else {
            message = .init(text: "请先获取模拟验证码。", isError: true)
            return false
        }
        guard code == "123456" else {
            message = .init(text: "验证码错误，请输入模拟验证码 123456。", isError: true)
            return false
        }
        code = ""
        self.issuedAt = nil
        issuedContact = nil
        message = nil
        return true
    }
}
